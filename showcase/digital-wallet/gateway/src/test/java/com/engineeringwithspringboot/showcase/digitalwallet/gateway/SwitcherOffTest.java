package com.engineeringwithspringboot.showcase.digitalwallet.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.context.TestPropertySource;

/** As it is unless somebody switches it on ({@link SmokeTest} has the default): no one is anybody. The stand-in is there here, and still can't be steered. */
@TestPropertySource(properties = "DEMO_ACCOUNT_SWITCHER=false")
class SwitcherOffTest extends EdgeTest {

    @ParameterizedTest
    @MethodSource("com.engineeringwithspringboot.showcase.digitalwallet.gateway.RoutesTest#operations")
    void everythingButTheNetworksEventsIs401(RoutesTest.Operation operation) {
        for (var who : new String[] {null, ADA, OPERATOR}) {
            var response = send(request(operation.method(), operation.path(), who));
            if (operation.path().equals("/webhooks/payments")) {
                assertThat(response.statusCode()).isEqualTo(200);
                SERVICES.reset();
            } else {
                assertRefused(response, 401, "not-signed-in");
            }
        }
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void theRestWorksAndSaysSo() {
        assertThat(get("/api/meta", null).body()).contains("\"accountSwitcher\":false").contains("\"demo\":true");
        assertThat(get("/api/system/health", null).statusCode()).isEqualTo(200);
        assertThat(get("/api/docs/wallet-service", null).statusCode()).isEqualTo(200);
        assertThat(get("/", null).statusCode()).isEqualTo(200);
        assertRefused(get("/api/nothing", null), 404, "not-found");
    }
}
