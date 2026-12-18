package com.engineeringwithspringboot.showcase.paymentsystem.payments.stream;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.PaymentsProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Http;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * Kafka Connect's REST API, for our one connector. Not observed: the calls come from a loop, and each would start an
 * empty trace of its own.
 */
@Component
class KafkaConnect {

    private static final String FAILED = "FAILED";
    private static final String RUNNING = "RUNNING";

    @JsonIgnoreProperties(ignoreUnknown = true)
    record State(String state) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Status(State connector, List<State> tasks) {

        boolean failed() {
            return FAILED.equals(connector.state()) || tasks.stream().anyMatch(t -> FAILED.equals(t.state()));
        }

        boolean running() {
            return RUNNING.equals(connector.state()) && !tasks.isEmpty()
                    && tasks.stream().allMatch(t -> RUNNING.equals(t.state()));
        }
    }

    private final RestClient rest;
    private final String name;

    KafkaConnect(PaymentsProperties properties) {
        var stream = properties.changeStream();
        this.name = stream.connector();
        this.rest = Http.client(RestClient.builder(), stream.connectUrl(), Duration.ofSeconds(1), Duration.ofSeconds(4));
    }

    /** True if this changed anything: an unchanged config isn't sent, since Connect restarts the connector for it. */
    boolean register(Map<String, String> config) {
        if (config().filter(config::equals).isPresent()) {
            return false;
        }
        rest.put().uri("/connectors/{name}/config", name).contentType(MediaType.APPLICATION_JSON).body(config)
                .retrieve().toBodilessEntity();
        return true;
    }

    private Optional<Map<String, String>> config() {
        try {
            var config = rest.get().uri("/connectors/{name}/config", name).retrieve()
                    .body(new ParameterizedTypeReference<Map<String, String>>() { });
            config.remove("name");                       // added by Connect
            return Optional.of(config);
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    /** Empty when Connect doesn't know the connector (yet). */
    Optional<Status> status() {
        try {
            return Optional.ofNullable(rest.get().uri("/connectors/{name}/status", name).retrieve().body(Status.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    void restartFailed() {
        rest.post().uri("/connectors/{name}/restart?includeTasks=true&onlyFailed=true", name).retrieve().toBodilessEntity();
    }

    /** Whether a restarted connector would carry on from a saved position rather than snapshot again. */
    boolean positionSaved() {
        var offsets = rest.get().uri("/connectors/{name}/offsets", name).retrieve().body(JsonNode.class);
        return offsets != null && !offsets.path("offsets").isEmpty();
    }
}
