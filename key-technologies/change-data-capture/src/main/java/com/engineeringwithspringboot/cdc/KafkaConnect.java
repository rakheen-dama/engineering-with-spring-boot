package com.engineeringwithspringboot.cdc;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * A thin client for Kafka Connect's REST API: connectors are registered, paused and inspected with plain
 * HTTP calls. Debezium itself runs inside the Connect worker, not in this app.
 * See https://kafka.apache.org/documentation/#connect_rest
 */
@Component
public class KafkaConnect {

    private final RestClient rest;

    KafkaConnect(CdcProperties properties) {
        this.rest = RestClient.create(properties.connect().url().toString());
    }

    /** Creates the connector, or updates its config if it exists. */
    public void put(String name, Map<String, String> config) {
        rest.put().uri("/connectors/{name}/config", name).contentType(MediaType.APPLICATION_JSON)
                .body(config).retrieve().toBodilessEntity();
    }

    public void delete(String name) {
        rest.delete().uri("/connectors/{name}", name).retrieve()
                .onStatus(HttpStatusCode::is4xxClientError, (request, response) -> { })   // already gone
                .toBodilessEntity();
    }

    public void pause(String name) {
        rest.put().uri("/connectors/{name}/pause", name).retrieve().toBodilessEntity();
    }

    public void resume(String name) {
        rest.put().uri("/connectors/{name}/resume", name).retrieve().toBodilessEntity();
    }

    /** {"connector":{"state":"RUNNING"}, "tasks":[{"id":0,"state":"RUNNING"}]} */
    public JsonNode status(String name) {
        return rest.get().uri("/connectors/{name}/status", name).retrieve().body(JsonNode.class);
    }

    /** The source offset Connect has stored. For Debezium's Postgres connector: {"lsn": ..., "txId": ...}. */
    public JsonNode offsets(String name) {
        return rest.get().uri("/connectors/{name}/offsets", name).retrieve().body(JsonNode.class);
    }

    /** The last WAL position Debezium has published and Connect has saved, or -1 if none yet. */
    public long sourceLsn(String name) {
        var offsets = offsets(name).path("offsets");
        return offsets.isEmpty() ? -1 : offsets.get(0).path("offset").path("lsn").asLong(-1);
    }

    /** Waits until the connector and its task are RUNNING; a FAILED task throws with Connect's stack trace. */
    public void awaitRunning(String name, Duration timeout) {
        var deadline = Instant.now().plus(timeout);
        String last = "not registered";
        while (Instant.now().isBefore(deadline)) {
            try {
                var status = status(name);
                var task = status.path("tasks").path(0);
                if ("FAILED".equals(task.path("state").asString())) {
                    throw new IllegalStateException("connector " + name + " failed: " + task.path("trace").asString());
                }
                if ("RUNNING".equals(status.path("connector").path("state").asString())
                        && "RUNNING".equals(task.path("state").asString())) {
                    return;
                }
                last = status.toString();
            } catch (org.springframework.web.client.HttpClientErrorException.NotFound e) {
                last = "not found yet";
            }
            sleep();
        }
        throw new IllegalStateException("connector " + name + " not running after " + timeout + ": " + last);
    }

    private static void sleep() {
        try {
            Thread.sleep(200);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
