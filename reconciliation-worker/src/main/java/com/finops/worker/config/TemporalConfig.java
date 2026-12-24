package com.finops.worker.config;

import com.finops.worker.workflow.ImportActivitiesImpl;
import com.finops.worker.workflow.ImportWorkflowImpl;
import com.finops.worker.workflow.ReleaseCheckWorkflowImpl;
import com.finops.worker.workflow.RunActivitiesImpl;
import com.finops.worker.workflow.RunWorkflowImpl;
import com.uber.m3.tally.RootScopeBuilder;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.OpenTelemetry;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowClientOptions;
import io.temporal.common.WorkerDeploymentVersion;
import io.temporal.common.reporter.MicrometerClientStatsReporter;
import io.temporal.opentelemetry.OpenTelemetryWorker;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import io.temporal.worker.Worker;
import io.temporal.worker.WorkerDeploymentOptions;
import io.temporal.worker.WorkerFactory;
import io.temporal.worker.WorkerFactoryOptions;
import io.temporal.worker.WorkerOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Connects to Temporal and runs the workflows and activities of the task queue. */
@Configuration
public class TemporalConfig {

    @Bean(destroyMethod = "shutdown")
    public WorkflowServiceStubs workflowServiceStubs(@Value("${temporal.target}") String target, MeterRegistry metrics) {
        return WorkflowServiceStubs.newServiceStubs(WorkflowServiceStubsOptions.newBuilder()
                .setTarget(target)
                .setMetricsScope(new RootScopeBuilder().reporter(new MicrometerClientStatsReporter(metrics))
                        .reportEvery(com.uber.m3.util.Duration.ofSeconds(10)))
                .build());
    }

    /** Workflows continue the trace of the request that started them. */
    @Bean
    public WorkflowClient workflowClient(WorkflowServiceStubs stubs, OpenTelemetry openTelemetry,
                                         @Value("${temporal.namespace}") String namespace) {
        WorkflowClientOptions.Builder options = WorkflowClientOptions.newBuilder().setNamespace(namespace);
        OpenTelemetryWorker.configureTracing(options, WorkerFactoryOptions.newBuilder(), openTelemetry);
        return WorkflowClient.newInstance(stubs, options.build());
    }

    @Bean(initMethod = "start", destroyMethod = "shutdown")
    @ConditionalOnBooleanProperty("reconciliation.worker.enabled")
    public WorkerFactory workerFactory(WorkflowClient client, OpenTelemetry openTelemetry,
                                       ImportActivitiesImpl importActivities, RunActivitiesImpl runActivities,
                                       @Value("${temporal.task-queue}") String taskQueue,
                                       @Value("${temporal.worker.max-concurrent-activities}") int activities,
                                       @Value("${temporal.worker.max-concurrent-workflows}") int workflows,
                                       @Value("${temporal.worker.deployment-name}") String deployment,
                                       @Value("${temporal.worker.build-id}") String buildId) {
        WorkerFactoryOptions.Builder options = WorkerFactoryOptions.newBuilder();
        OpenTelemetryWorker.configureTracing(WorkflowClientOptions.newBuilder(), options, openTelemetry);
        WorkerFactory factory = WorkerFactory.newInstance(client, options.build());
        Worker worker = factory.newWorker(taskQueue, WorkerOptions.newBuilder()
                .setDeploymentOptions(version(deployment, buildId))
                .setMaxConcurrentActivityExecutionSize(activities)
                .setMaxConcurrentWorkflowTaskExecutionSize(workflows)
                .build());
        worker.registerWorkflowImplementationTypes(ImportWorkflowImpl.class, RunWorkflowImpl.class,
                ReleaseCheckWorkflowImpl.class);
        worker.registerActivitiesImplementations(importActivities, runActivities);
        return factory;
    }

    /** Temporal gives a workflow only to workers of its own version. Without a version every worker gets everything. */
    static WorkerDeploymentOptions version(String deployment, String buildId) {
        if (deployment.isBlank() != buildId.isBlank()) {
            throw new IllegalStateException("Set both TEMPORAL_DEPLOYMENT_NAME and TEMPORAL_WORKER_BUILD_ID, or none of them");
        }
        return deployment.isBlank() ? null : WorkerDeploymentOptions.newBuilder()
                .setUseVersioning(true)
                .setVersion(new WorkerDeploymentVersion(deployment, buildId))
                .build();
    }
}
