package com.engineeringwithspringboot.consistenthashing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/** The demo endpoints, end to end: modulo 4 -> 5 nodes, then every key read again. */
@ConsistentHashingTest
class EndpointsTest {

    @LocalServerPort
    int port;

    @Test
    void growingModuloShowsMissesOnTheOldNodes() {
        var http = RestClient.create("http://localhost:" + port);
        http.post().uri("/cluster/members?strategy=modulo").contentType(MediaType.APPLICATION_JSON)
                .body(List.of("node-1", "node-2", "node-3", "node-4")).retrieve().toBodilessEntity();
        http.post().uri("/cluster/fill?strategy=modulo&keys=2000").retrieve().toBodilessEntity();
        http.post().uri("/cluster/members?strategy=modulo").contentType(MediaType.APPLICATION_JSON)
                .body(List.of("node-1", "node-2", "node-3", "node-4", "node-5")).retrieve().toBodilessEntity();

        var readAll = http.post().uri("/cluster/read-all?strategy=modulo&keys=2000").retrieve().body(Map.class);
        assertThat(((Number) readAll.get("misses")).longValue()).isGreaterThan(1_400);
    }

    @Test
    void oneKeyReportsItsOwnerAndAnUnknownStrategyIsA400() {
        var http = RestClient.create("http://localhost:" + port);
        var put = http.put().uri("/cache/product:7?strategy=slots").contentType(MediaType.TEXT_PLAIN).body("hello")
                .retrieve().body(Map.class);
        var get = http.get().uri("/cache/product:7?strategy=slots").retrieve().body(Map.class);
        assertThat(get).containsEntry("value", "hello").containsEntry("node", put.get("node"));

        var status = http.get().uri("/cache/product:7?strategy=nope").exchange((request, response) -> response.getStatusCode());
        assertThat(status).isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
