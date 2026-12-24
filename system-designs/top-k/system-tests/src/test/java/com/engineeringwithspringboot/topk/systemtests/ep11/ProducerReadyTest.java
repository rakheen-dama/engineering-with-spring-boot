package com.engineeringwithspringboot.topk.systemtests.ep11;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.topk.systemtests.support.Infra;
import com.engineeringwithspringboot.topk.systemtests.support.Service;
import com.engineeringwithspringboot.topk.systemtests.support.SystemTest;
import com.engineeringwithspringboot.topk.systemtests.support.SystemUnderTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * view-ingest starts its producer before it takes requests: Kafka knows its transactional id although no view has been
 * sent. Otherwise the first player pays for that start, and gets a 503 when it takes longer than {@code max.block.ms}.
 */
class ProducerReadyTest extends SystemTest {

    private final String prefix = "ready-" + UUID.randomUUID() + "-";

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.INGEST, "ingest.transaction-id-prefix", prefix);
    }

    @Test
    void theProducerIsStartedBeforeTheFirstRequest() throws Exception {
        try (var admin = Infra.admin()) {
            assertThat(admin.listTransactions().all().get()).as("transactional ids Kafka knows")
                    .anyMatch(t -> t.transactionalId().startsWith(prefix));
        }
    }
}
