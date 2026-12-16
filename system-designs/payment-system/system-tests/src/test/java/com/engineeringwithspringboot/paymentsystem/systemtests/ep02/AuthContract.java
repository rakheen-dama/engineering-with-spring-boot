package com.engineeringwithspringboot.paymentsystem.systemtests.ep02;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.paymentsystem.systemtests.support.Http;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.Service;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.SystemTest;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.TestClock;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Episode 2: someone who has seen one of a merchant's requests (a proxy's log, a leaked trace, a debugging dump) can
 * neither send it again, nor change it, nor send it later. {@code gateway.auth}: {@code api-key} ❌ |
 * {@code signed}.
 */
abstract class AuthContract extends SystemTest {

    private final TestClock gatewayClock = new TestClock();

    protected abstract String option();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.GATEWAY, "gateway.auth", option()).bean(Service.GATEWAY, gatewayClock);
    }

    @AfterEach
    void resetClock() {
        gatewayClock.reset();
    }

    private static String intent(long amount) {
        return Http.json(Map.of("amount", amount, "currency", "usd", "description", "a mug"));
    }

    @Test
    void theMerchantsOwnRequestsAreAccepted() {
        var created = api.send(api.prepare("POST", "/v1/payment-intents", intent(2499), null));
        assertThat(created.status()).isEqualTo(201);
        assertThat(api.intentResponse(created.json().path("id").asString()).status()).isEqualTo(200);
    }

    /**
     * Not the episode's lesson, so every option must pass it: a caller with no key can't claim to be a merchant by
     * sending the header the services trust, whatever spelling of the path it uses to slip past the filter.
     */
    @Test
    void noPathSpellingLetsACallerNameItsOwnMerchant() {
        var id = newIntent(1234);
        var spoof = Map.of("X-Merchant-Id", system.merchant().id());
        for (var path : java.util.List.of("/v1/payment-intents/" + id, "/%761/payment-intents/" + id,
                "/v1;x=1/payment-intents/" + id, "//v1/payment-intents/" + id, "/v1/./payment-intents/" + id)) {
            var response = Http.send("GET", java.net.URI.create(system.uri(Service.GATEWAY) + path), spoof, null,
                    Duration.ofSeconds(5));
            assertThat(response.status()).as("GET %s with a spoofed X-Merchant-Id: %s", path, response.text())
                    .isIn(400, 401, 404);
        }
    }

    @Test
    void aCapturedRequestCannotBeSentAgain() {
        var captured = api.prepare("POST", "/v1/payment-intents", intent(2499), null);
        assertThat(api.send(captured).status()).isEqualTo(201);

        var replayed = api.send(captured);

        assertThat(replayed.status()).as("the same request, replayed: %s", replayed.text()).isEqualTo(401);
    }

    @Test
    void aCapturedRequestCannotBeChanged() {
        var captured = api.prepare("POST", "/v1/payment-intents", intent(100), null);

        var altered = api.send(captured.withBody(intent(250_000)));

        assertThat(altered.status()).as("the captured headers on another body: %s", altered.text()).isEqualTo(401);
    }

    @Test
    void aCapturedRequestCannotBeSentLater() {
        var captured = api.prepare("POST", "/v1/payment-intents", intent(2499), null);
        gatewayClock.advance(Duration.ofMinutes(6));

        var late = api.send(captured);

        assertThat(late.status()).as("sent six minutes after it was made: %s", late.text()).isEqualTo(401);
    }
}
