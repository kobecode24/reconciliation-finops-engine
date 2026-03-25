package com.finops.worker.config;

import com.finops.worker.workflow.ReconciliationActivitiesImpl;
import com.finops.worker.workflow.ReconciliationWorkflowImpl;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowClientOptions;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import io.temporal.worker.Worker;
import io.temporal.worker.WorkerFactory;
import io.temporal.worker.WorkerOptions;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.util.List;

/**
 * Temporal workflow engine configuration.
 *
 * <p>Connects to the Temporal server and registers workflows + activities.
 *
 * <p>Registration rules (Reports 5 & 6 — validated against Temporal SDK design):
 * <ul>
 *   <li><strong>Workflows → registered by {@code .class}</strong>: Temporal instantiates
 *       a fresh, isolated object per execution via reflection to guarantee determinism
 *       during event-sourced replay. Shared mutable state is forbidden.</li>
 *   <li><strong>Activities → registered by instance</strong>: Activities are stateless
 *       from Temporal's perspective (outputs are recorded in history). The singleton
 *       instance can hold Spring-managed dependencies ({@code @Autowired} repositories,
 *       connection pools) safely across concurrent workflow executions.</li>
 * </ul>
 */
@Slf4j
@Configuration
public class TemporalConfig {

    @Value("${temporal.target}")
    private String target;

    @Value("${temporal.namespace}")
    private String namespace;

    @Value("${temporal.task-queue}")
    private String taskQueue;

    // ── Change 44: Externalized concurrency (WSL2/JVM Crash Reports) ──
    // Previously hardcoded. Now injectable via application.yml or application-local.yml
    // to allow per-environment tuning without recompilation.
    @Value("${temporal.worker.max-concurrent-activities:5}")
    private int maxConcurrentActivities;

    @Value("${temporal.worker.max-concurrent-workflows:10}")
    private int maxConcurrentWorkflows;

    @Value("${temporal.worker.max-activity-pollers:2}")
    private int maxActivityPollers;

    @Value("${temporal.worker.max-workflow-pollers:2}")
    private int maxWorkflowPollers;

    @Bean
    public WorkflowServiceStubs workflowServiceStubs() {
        return WorkflowServiceStubs.newServiceStubs(
                WorkflowServiceStubsOptions.newBuilder()
                        .setTarget(target)
                        .build());
    }

    /**
     * Creates WorkflowClient with explicit JwtContextPropagator registration.
     *
     * <p><strong>Boss-Level Trap #3 (Fact-Checked):</strong> The Temporal SDK javadoc
     * mandates {@code setContextPropagators()} on WorkflowClientOptions. Spring Boot
     * does NOT auto-discover ContextPropagator implementations. Without this line,
     * the JwtContextPropagator class exists but is never invoked — JWT silently dies
     * across {@code Workflow.await()} suspension.
     *
     * @see JwtContextPropagator
     * @see <a href="https://www.javadoc.io/static/io.temporal/temporal-sdk/1.0.0/io/temporal/common/context/ContextPropagator.html">Temporal SDK ContextPropagator</a>
     */
    @Bean
    public WorkflowClient workflowClient(WorkflowServiceStubs stubs, JwtDecoder jwtDecoder) {
        return WorkflowClient.newInstance(stubs,
                WorkflowClientOptions.newBuilder()
                        .setNamespace(namespace)
                        .setContextPropagators(List.of(new JwtContextPropagator(jwtDecoder)))
                        .build());
    }

    @Bean
    public WorkerFactory workerFactory(WorkflowClient client) {
        return WorkerFactory.newInstance(client);
    }

    @Bean
    public String taskQueue() {
        return taskQueue;
    }

    /**
     * Creates and starts the Temporal Worker that polls the reconciliation task queue.
     *
     * <p>The worker is the localized execution engine — it long-polls the Temporal server
     * for workflow and activity tasks. Without {@code factory.start()}, workflows remain
     * perpetually queued on the server waiting for compute resources.
     *
     * <p><strong>Change 8 — Worker Capacity Tuning:</strong>
     * <ul>
     *   <li>{@code MaxConcurrentActivityExecutionSize=5}: Caps concurrent file processing
     *       to prevent OOM. Each 41.5MB file consumes ~200MB heap during parse + persist.</li>
     *   <li>{@code MaxConcurrentWorkflowTaskExecutionSize=10}: Lightweight workflow state
     *       transitions don't need heavy limits.</li>
     *   <li>{@code Pollers=2}: Pollers << Executors to avoid thundering herd on task queue.</li>
     * </ul>
     *
     * @param factory        the WorkerFactory that manages internal thread pools
     * @param activitiesImpl Spring-managed activity implementation (with autowired repos)
     * @return the configured and started Worker
     */
    @Bean
    public Worker reconciliationWorker(WorkerFactory factory,
                                        ReconciliationActivitiesImpl activitiesImpl) {
        Worker worker = factory.newWorker(taskQueue, WorkerOptions.newBuilder()
                .setMaxConcurrentActivityExecutionSize(maxConcurrentActivities)
                .setMaxConcurrentWorkflowTaskExecutionSize(maxConcurrentWorkflows)
                .setMaxConcurrentActivityTaskPollers(maxActivityPollers)
                .setMaxConcurrentWorkflowTaskPollers(maxWorkflowPollers)
                .build());

        // Workflow: registered by class → Temporal instantiates per-execution via reflection
        worker.registerWorkflowImplementationTypes(ReconciliationWorkflowImpl.class);

        // Activities: registered by instance → Spring singleton with @Autowired dependencies
        worker.registerActivitiesImplementations(activitiesImpl);

        // Start the factory's background gRPC polling threads
        factory.start();

        log.info("Temporal worker started: taskQueue={}, namespace={}, activities={}, workflows={}, actPollers={}, wfPollers={}",
                taskQueue, namespace, maxConcurrentActivities, maxConcurrentWorkflows, maxActivityPollers, maxWorkflowPollers);
        return worker;
    }
}
