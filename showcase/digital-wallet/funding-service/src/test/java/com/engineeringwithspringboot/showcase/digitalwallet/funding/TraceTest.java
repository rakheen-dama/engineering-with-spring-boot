package com.engineeringwithspringboot.showcase.digitalwallet.funding;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.FundingTest;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Postgres;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/** What the worker does for a top-up, long after its request has ended, is in that request's trace. */
@TestPropertySource(properties = {"TRACING_SAMPLING=0", "management.tracing.export.enabled=true",
        "OTLP_TRACES_ENDPOINT=http://127.0.0.1:9/v1/traces"})
class TraceTest extends FundingTest {

    private static final String TRACE = "0af7651916cd43dd8448eb211c80319c";

    @DynamicPropertySource
    static void ownDatabase(DynamicPropertyRegistry registry) {
        registry.add("FUNDING_DB_URL", () -> Postgres.another("funding_traced"));
    }

    @Test
    void theWorkerContinuesTheTraceOfTheRequest() {
        for (var sampled : new String[] {"01", "00"}) {
            var ada = person(0);
            var id = api.traced("00-" + TRACE + "-b7ad6b7169203331-" + sampled).topUp(ada, "k", 1_000).text("id");
            NETWORK.settle(id, "succeeded");
            due(id);
            awaitStatus(id, "credited");
            assertThat(NETWORK.trace("charge", ada.cardAtNetwork())).matches("00-" + TRACE + "-[0-9a-f]{16}-" + sampled);
            assertThat(NETWORK.trace("find", id)).matches("00-" + TRACE + "-[0-9a-f]{16}-" + sampled);
            assertThat(WALLET.trace("top_up", ada.accountId())).matches("00-" + TRACE + "-[0-9a-f]{16}-" + sampled);
        }
    }
}
