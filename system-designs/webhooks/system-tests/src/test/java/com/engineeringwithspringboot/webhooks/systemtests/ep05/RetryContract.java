package com.engineeringwithspringboot.webhooks.systemtests.ep05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.webhooks.systemtests.support.Customer.Rule;
import com.engineeringwithspringboot.webhooks.systemtests.support.Service;
import com.engineeringwithspringboot.webhooks.systemtests.support.SystemTest;
import com.engineeringwithspringboot.webhooks.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Episode 5: retries ride out an outage, don't come back as one wave, and stop for good when there's no point.
 * {@code delivery.retry}: {@code immediate} ❌ | {@code backoff} ❌ (no jitter) | {@code backoff-jitter}.
 * The breaker is off here (episode 6), so the retry schedule alone decides every attempt.
 */
abstract class RetryContract extends SystemTest {

    // Enough that a delivery whose retries come early can't use them all up before the slowest has failed three
    // times (anOutageIsRiddenOut waits for that); immediate retries still use them all up in milliseconds.
    private static final int MAX_ATTEMPTS = 10;
    private static final Duration BASE = Duration.ofSeconds(1);

    protected abstract String retry();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.DELIVERY, "delivery.retry", retry())
                .set(Service.DELIVERY, "delivery.breaker", "none")
                .set(Service.DELIVERY, "delivery.max-attempts", MAX_ATTEMPTS)
                .set(Service.DELIVERY, "delivery.retry-base", "1s")
                .set(Service.DELIVERY, "delivery.retry-cap", "2s")
                // A hundred deliveries to one endpoint may all be in flight at once (the herd below).
                .set(Service.DELIVERY, "delivery.concurrency-per-endpoint", 100)
                .set(Service.DELIVERY, "delivery.workers", 100)
                .set(Service.DELIVERY, "delivery.timeout", "30s")
                .set(Service.DELIVERY, "delivery.lease", "60s");
    }

    @Test
    void anOutageIsRiddenOut() {
        var account = newAccount();
        var endpoint = activeEndpoint(account, "flaky", List.of(Rule.fail(503)), CREATED);
        for (int i = 0; i < 20; i++) {
            api.createOrder(account, 100 + i);
        }

        // The endpoint stays down until every delivery has failed three times (or given up).
        await().atMost(Duration.ofSeconds(30)).until(() -> {
            var deliveries = api.deliveries(account, endpoint.id());
            return deliveries.size() == 20 && deliveries.stream()
                    .allMatch(d -> d.get("attempts").asInt() >= 3 || d.get("status").asString().equals("DEAD"));
        });
        customer.configure("flaky", List.of(endpoint.secret()), List.of(), false);

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(customer.applied("flaky"))
                .as("every event delivered once the endpoint is back").hasSize(20));
    }

    @Test
    void retriesOfDeliveriesThatFailedTogetherSpreadOut() {
        var account = newAccount();
        int herd = 100;
        // Every first attempt is held, then all fail at once, as when an endpoint falls over under load.
        var endpoint = activeEndpoint(account, "herd",
                List.of(Rule.hold().thenStatus(503).times(herd), Rule.fail(503)), CREATED);
        for (int i = 0; i < herd; i++) {
            api.createOrder(account, 100 + i);
        }
        await().atMost(Duration.ofSeconds(30)).until(() -> customer.stats("herd").get("inFlight").asInt() == herd);
        customer.release("herd");

        var scheduled = await().atMost(Duration.ofSeconds(30)).until(
                () -> firstRetries(api.deliveries(account, endpoint.id())), retries -> retries.size() == herd);
        var p10 = scheduled.get(herd / 10);
        var p90 = scheduled.get(herd * 9 / 10);
        // The first retry's backoff window is BASE. Spread across at least half of it, not bunched up.
        assertThat(Duration.between(p10, p90))
                .as("p10-p90 spread of the scheduled first retries (window %s)", BASE)
                .isGreaterThanOrEqualTo(BASE.dividedBy(2));
    }

    @Test
    void aDeliveryThatNeverSucceedsEndsDeadAndCanBeReplayed() {
        var account = newAccount();
        var endpoint = activeEndpoint(account, "broken", List.of(Rule.fail(500)), CREATED);
        api.createOrder(account, 100);

        var dead = await().atMost(Duration.ofSeconds(40)).until(() -> api.deliveries(account, endpoint.id()),
                d -> d.size() == 1 && d.getFirst().get("status").asString().equals("DEAD")).getFirst();
        assertThat(dead.get("attempts").asInt()).isEqualTo(MAX_ATTEMPTS);
        assertThat(customer.events("broken", null)).hasSize(MAX_ATTEMPTS);

        customer.configure("broken", List.of(endpoint.secret()), List.of(), false);
        assertThat(api.replay(account, dead.get("id").asLong())).isEqualTo(202);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(customer.applied("broken")).hasSize(1));
    }

    @Test
    void anEndpointThatAnswersGoneIsNotCalledAgain() {
        var account = newAccount();
        var gone = activeEndpoint(account, "gone", List.of(Rule.fail(410)), CREATED);
        activeEndpoint(account, "witness", CREATED);

        api.createOrder(account, 100);
        await().atMost(Duration.ofSeconds(15)).until(() -> api.deliveries(account, gone.id()),
                d -> d.size() == 1 && d.getFirst().get("status").asString().equals("DEAD"));
        api.createOrder(account, 200);

        await().atMost(Duration.ofSeconds(15)).until(() -> customer.applied("witness").size() == 2);
        assertThat(customer.events("gone", null)).as("one request, then never again").hasSize(1);
        assertThat(api.deliveries(account, gone.id())).hasSize(1);
    }

    /** When each delivery's first retry was scheduled for, sorted. */
    private static List<Instant> firstRetries(List<JsonNode> deliveries) {
        return deliveries.stream()
                .flatMap(d -> d.get("log").valueStream().filter(a -> a.get("attempt").asInt() == 1))
                .filter(a -> !a.get("nextAttemptAt").isNull())
                .map(a -> Instant.parse(a.get("nextAttemptAt").asString()))
                .sorted().toList();
    }
}
