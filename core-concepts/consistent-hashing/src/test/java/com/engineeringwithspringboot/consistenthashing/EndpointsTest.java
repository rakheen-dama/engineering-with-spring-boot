package com.engineeringwithspringboot.consistenthashing;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.consistenthashing.nodes.CacheNodes;
import com.engineeringwithspringboot.consistenthashing.support.CacheNodeContainers;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/** The demo endpoints, end to end. */
@ConsistentHashingTest
class EndpointsTest {

    static final int SPARE_INDEX = 5;  // node-6, not a member of the demo's cluster

    @LocalServerPort
    int port;

    @Autowired
    CacheNodes nodes;

    @Autowired
    CacheNodeContainers containers;

    RestClient http() {
        return RestClient.create("http://localhost:" + port);
    }

    @Test
    void growingModuloShowsMissesOnTheOldNodes() {
        var http = http();
        members(http, "modulo", List.of("node-1", "node-2", "node-3", "node-4"));
        http.post().uri("/cluster/fill?strategy=modulo&keys=2000").retrieve().toBodilessEntity();
        members(http, "modulo", List.of("node-1", "node-2", "node-3", "node-4", "node-5"));

        var readAll = http.post().uri("/cluster/read-all?strategy=modulo&keys=2000").retrieve().body(Map.class);
        assertThat(((Number) readAll.get("misses")).longValue()).isGreaterThan(1_400);
    }

    @Test
    void oneKeyReportsItsOwnerAndAnUnknownStrategyIsA400() {
        var http = http();
        var put = http.put().uri("/cache/product:7?strategy=slots").contentType(MediaType.TEXT_PLAIN).body("hello")
                .retrieve().body(Map.class);
        var get = http.get().uri("/cache/product:7?strategy=slots").retrieve().body(Map.class);
        assertThat(get).containsEntry("value", "hello").containsEntry("node", put.get("node"));

        var status = http.get().uri("/cache/product:7?strategy=nope").exchange((request, response) -> response.getStatusCode());
        assertThat(status).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    /** A repeated name used to make the slot table's hand-over loop spin forever (the quotas covered half the slots). */
    @Test
    void repeatedMemberNamesAreA400() {
        var status = http().post().uri("/cluster/members?strategy=slots").contentType(MediaType.APPLICATION_JSON)
                .body(List.of("node-1", "node-1")).exchange((request, response) -> response.getStatusCode());
        assertThat(status).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void readAllReportsTheKeysItRead() {
        var readAll = http().post().uri("/cluster/read-all?strategy=ring-vnodes&keys=0").retrieve().body(Map.class);
        assertThat(((Number) readAll.get("keys")).intValue()).isEqualTo(1);
    }

    /** node-6 is only the spare: it dying must not take down the cluster view of the members. */
    @Test
    void aDeadSpareIsReportedUnavailableAndTheRestStillAnswer() {
        containers.pause(SPARE_INDEX);
        try {
            var cluster = http().get().uri("/cluster?strategy=ring-vnodes").retrieve().body(Map.class);
            @SuppressWarnings("unchecked")
            var reported = (List<Map<String, Object>>) cluster.get("nodes");
            assertThat(reported).hasSize(6);
            assertThat(reported).filteredOn(node -> node.get("node").equals("node-6"))
                    .singleElement().satisfies(node -> assertThat(node).containsEntry("up", false));
            assertThat(reported).filteredOn(node -> !node.get("node").equals("node-6"))
                    .allSatisfy(node -> assertThat(node).containsEntry("up", true));
        } finally {
            containers.unpause(SPARE_INDEX);
            nodes.replace("node-6", containers.uri(SPARE_INDEX));
        }
    }

    private static void members(RestClient http, String strategy, List<String> members) {
        http.post().uri("/cluster/members?strategy=" + strategy).contentType(MediaType.APPLICATION_JSON)
                .body(members).retrieve().toBodilessEntity();
    }
}
