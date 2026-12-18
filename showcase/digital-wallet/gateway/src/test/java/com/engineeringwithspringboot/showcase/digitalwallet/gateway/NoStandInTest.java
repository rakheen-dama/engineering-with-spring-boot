package com.engineeringwithspringboot.showcase.digitalwallet.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** Production has no address for the stand-in, and so no demo controls, even with the account switcher on. */
@TestPropertySource(properties = "gateway.services.outside-world.url=")
class NoStandInTest extends EdgeTest {

    @Test
    void thereIsNoDemo() {
        for (var path : new String[] {"/api/demo", "/api/demo/network/faults", "/api/demo/crowd/runs", "/api/docs/outside-world"}) {
            assertRefused(get(path, null), 404, "not-found");
            assertRefused(send(request("POST", path, OPERATOR)), 404, "not-found");
        }
        assertThat(SERVICES.received).isEmpty();
        assertThat(get("/api/meta", null).body()).contains("\"demo\":false").contains("\"accountSwitcher\":true");
        assertThat(get("/api/system/health", null).body()).contains("\"gateway\":\"UP\"").contains("\"wallet-service\":")
                .doesNotContain("outside-world");
        assertThat(get("/api/wallet", ADA).statusCode()).isEqualTo(200);
    }
}
