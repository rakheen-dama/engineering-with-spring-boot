package com.engineeringwithspringboot.webhooks.systemtests.ep09;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.webhooks.systemtests.support.Service;
import com.engineeringwithspringboot.webhooks.systemtests.support.SystemTest;
import com.engineeringwithspringboot.webhooks.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Episode 9b: a merchant rotates its signing secret and rolls the new one out to its servers when it can. No
 * delivery may be rejected on the way. The secret lives in subscription-service; delivery-service signs with its
 * copy, and must stop using the old secret at its expiry by its own clock, with no further event.
 * {@code subscriptions.rotation}: {@code immediate} ❌ | {@code overlap}.
 */
abstract class RotationContract extends SystemTest {

    protected abstract String rotation();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.SUBSCRIPTIONS, "subscriptions.rotation", rotation())
                .set(Service.SUBSCRIPTIONS, "subscriptions.rotation-overlap", "10s");
    }

    @Test
    void rotatingTheSecretRejectsNoDelivery() {
        var account = newAccount();
        var endpoint = activeEndpoint(account, "rotating", CREATED);

        var rotation = api.rotateSecret(account, endpoint.id());
        var newSecret = rotation.get("secret").asString();
        awaitReplica(endpoint.id(), rotation.at("/endpoint/version").asLong());

        // Before the customer deploys the new secret: its servers still verify with the old one.
        orders(account, 3);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(customer.applied("rotating"))
                .as("deliveries accepted by servers that still have the old secret").hasSize(3));

        // The customer deploys the new secret.
        customer.configure("rotating", List.of(newSecret), List.of(), false);
        orders(account, 3);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(customer.applied("rotating"))
                .as("deliveries accepted by servers with the new secret").hasSize(3));

        // After the overlap, only the new secret signs.
        var expiry = rotation.path("previousExpiresAt");
        var oldSecretExpires = expiry.isString() ? Instant.parse(expiry.asString()) : Instant.now();
        await().atMost(Duration.ofSeconds(20)).until(() -> Instant.now().isAfter(oldSecretExpires));
        orders(account, 1);
        var last = await().atMost(Duration.ofSeconds(15)).until(() -> customer.applied("rotating"), a -> a.size() == 4)
                .getLast();
        assertThat(last.at("/headers/webhook-signature").asString().split(" ")).as("signatures after the overlap")
                .hasSize(1);
        assertThat(customer.events("rotating", null)).as("nothing rejected")
                .allSatisfy(r -> assertThat(r.get("status").asInt()).isEqualTo(200));
    }

    private void orders(String account, int n) {
        for (int i = 0; i < n; i++) {
            api.createOrder(account, 100);
        }
    }
}
