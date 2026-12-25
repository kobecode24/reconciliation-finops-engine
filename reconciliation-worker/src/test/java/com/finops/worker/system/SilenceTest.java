package com.finops.worker.system;

import com.finops.worker.system.Measured.State;
import com.finops.worker.system.Services.Health;
import com.finops.worker.system.Services.Name;
import com.finops.worker.system.Services.ServiceDetail;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaAdmin;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** "There is no Prometheus" and "Prometheus has not answered" are two different things. */
class SilenceTest {

    private final Asking asking = new Asking();

    @AfterEach
    void stop() {
        asking.close();
    }

    private Platform.PlatformView ask(String url, boolean isWorker) {
        Prometheus prometheus = new Prometheus(url);
        TemporalQueries temporal = mock(TemporalQueries.class);
        Services services = new Services(asking, prometheus, mock(JdbcClient.class), mock(KafkaAdmin.class), temporal, Optional.empty(), isWorker);
        return new Platform(asking, prometheus, services, temporal, "", "").current();
    }

    private static Map<Name, ServiceDetail> byName(Platform.PlatformView view) {
        return view.services().stream().collect(Collectors.toMap(ServiceDetail::name, Function.identity()));
    }

    @Test
    @DisplayName("a Prometheus that is silent is not called missing")
    void silent() throws IOException {
        // Takes the connection and never answers, like a server with too much to do
        try (ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            Platform.PlatformView view = ask("http://localhost:" + server.getLocalPort(), false);

            assertThat(view.alerts().state()).isEqualTo(State.NO_ANSWER);
            assertThat(view.figures()).filteredOn(figure -> figure.key() != Platform.Key.STEPS_WAITING)
                    .allSatisfy(figure -> assertThat(figure.value()).isEqualTo(Measured.SILENT));
            var services = byName(view);
            assertThat(services.get(Name.GATEWAY).health()).isEqualTo(Health.NO_ANSWER);
            assertThat(services.get(Name.STORAGE).health()).isEqualTo(Health.NO_ANSWER);
            assertThat(services.get(Name.API).health()).as("it has just answered").isEqualTo(Health.HEALTHY);
            assertThat(services.get(Name.KAFKA).health()).as("asked directly").isEqualTo(Health.HEALTHY);
            assertThat(services.values()).extracting(ServiceDetail::copiesState).containsOnly(State.NO_ANSWER);
        }
    }

    @Test
    @DisplayName("without a Prometheus nobody measures, and nobody waits for an answer")
    void missing() {
        Platform.PlatformView view = ask("", true);

        assertThat(view.alerts().state()).isEqualTo(State.NOT_MEASURED);
        assertThat(view.figures()).filteredOn(figure -> figure.key() != Platform.Key.STEPS_WAITING)
                .allSatisfy(figure -> assertThat(figure.value()).isEqualTo(Measured.NOT));
        var services = byName(view);
        assertThat(services.get(Name.GATEWAY).health()).isEqualTo(Health.NOT_MEASURED);
        assertThat(services.get(Name.WORKER).health()).isEqualTo(Health.HEALTHY);
        assertThat(services).doesNotContainKey(Name.API);
        assertThat(services.values()).extracting(ServiceDetail::copiesState).containsOnly(State.NOT_MEASURED);
    }
}
