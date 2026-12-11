package com.engineeringwithspringboot.cassandra.consistency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.cassandra.CassandraIntegrationTest;
import com.engineeringwithspringboot.cassandra.support.CassandraCluster;
import com.engineeringwithspringboot.cassandra.support.Cql;
import com.engineeringwithspringboot.cassandra.support.Ids;
import com.engineeringwithspringboot.cassandra.support.Nodes;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 5: cassandra-3 is down for longer than {@code max_hint_window} (20 s here, 3 h by default), so the
 * coordinator stops keeping hints for it and the rename never reaches it, even after it is back. Then the app
 * reads the name once through each node. Afterwards every read returned the new name, and cassandra-3's own copy
 * is the new name: reading has repaired it.
 */
@CassandraIntegrationTest
public abstract class ReadRepairContractTest {

    static final Duration MAX_HINT_WINDOW = Duration.ofSeconds(20);

    @Autowired Map<String, DisplayNames> strategies;
    @Autowired Cql cql;
    @Autowired Nodes nodes;
    @Autowired CassandraCluster cluster;
    @Autowired Hints hints;

    protected abstract String strategy();

    DisplayNames names() {
        return strategies.get(strategy());
    }

    @Test
    void readingThroughEveryNodeLeavesEveryCopyCurrent() {
        long user = Ids.fresh();
        names().rename(user, "Ada", nodes.named("cassandra-1"));

        cluster.pause("cassandra-3");
        try {
            cluster.awaitDown("cassandra-3");
            var convicted = Instant.now();
            // Past the hint window: the coordinator now writes no hint for cassandra-3.
            await().pollDelay(MAX_HINT_WINDOW.plusSeconds(3)).atMost(MAX_HINT_WINDOW.plusSeconds(5)).until(() -> true);
            names().rename(user, "Ada Lovelace", nodes.named("cassandra-1"));
            assertThat(hints.filesFor("cassandra-1", "cassandra-3"))
                    .as("hint files cassandra-1 holds for cassandra-3, %s after the others convicted it",
                            Duration.between(convicted, Instant.now()))
                    .isZero();
        } finally {
            cluster.restore(cql.session(), "cassandra-3");
        }

        var read = new LinkedHashMap<String, Optional<String>>();
        for (var via : Nodes.names()) read.put(via, names().name(user, nodes.named(via)));
        var ownCopy = hints.ownCopy(user, "cassandra-3");

        assertThat(read).as("the name read through each coordinator")
                .allSatisfy((via, name) -> assertThat(name).as("via " + via).contains("Ada Lovelace"));
        assertThat(ownCopy).as("cassandra-3's own copy after those reads").contains("Ada Lovelace");
    }
}
