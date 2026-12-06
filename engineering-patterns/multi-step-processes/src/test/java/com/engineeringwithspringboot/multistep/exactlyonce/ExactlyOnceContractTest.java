package com.engineeringwithspringboot.multistep.exactlyonce;

import static com.engineeringwithspringboot.multistep.support.FailureInjector.Moment.SIDE_EFFECT_DONE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.multistep.OrderContractSupport;
import com.engineeringwithspringboot.multistep.Race;
import com.engineeringwithspringboot.multistep.order.OrderStatus;
import com.engineeringwithspringboot.multistep.support.Action;
import java.time.Duration;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The nastiest crash: <em>inside</em> a step, after the outside world changed but
 * before we wrote it down. Recovery cannot know whether the step happened, so it
 * runs it again. The customer must still be charged once and emailed once.
 */
public abstract class ExactlyOnceContractTest extends OrderContractSupport {

    @ParameterizedTest(name = "crash after {0} happened, before it was recorded")
    @EnumSource(value = Action.class, names = {"CHARGE", "RESERVE", "LABEL", "EMAIL"})
    void aStepThatRunsTwiceTakesEffectOnce(Action step) {
        var sku = newSku(5);
        long id = create(sku, 2);
        failures.crashOnce(id, step, SIDE_EFFECT_DONE);

        startAndSurviveCrash(id);

        var facts = awaitStatus(id, OrderStatus.COMPLETED);
        assertThat(facts.charges()).as("charges").isEqualTo(1);
        assertThat(facts.reservations()).as("reservations").isEqualTo(1);
        assertThat(facts.labels()).as("shipping labels").isEqualTo(1);
        assertThat(facts.confirmations()).as("confirmation emails").isEqualTo(1);
        assertThat(audit.stock(sku)).as("stock left").isEqualTo(3);
    }

    @Test
    void fiftyOrdersEachCrashingSomewhereRandomAreEachFulfilledOnce() throws InterruptedException {
        var sku = newSku(1_000);
        var random = new Random(42);
        var steps = List.of(Action.CHARGE, Action.RESERVE, Action.LABEL, Action.EMAIL);
        var crashAt = random.ints(50, 0, steps.size()).mapToObj(steps::get).toList();

        var ids = Race.values(Race.run(50, i -> {
            long id = create(sku, 1);
            failures.crashOnce(id, crashAt.get(i), SIDE_EFFECT_DONE);
            startAndSurviveCrash(id);
            return id;
        }));
        assertThat(ids).hasSize(50);

        await().atMost(SETTLE.plus(Duration.ofSeconds(15))).pollInterval(Duration.ofMillis(250)).untilAsserted(() ->
                assertThat(ids).allSatisfy(id ->
                        assertThat(audit.facts(id).status()).as("order %d", id).isEqualTo(OrderStatus.COMPLETED)));

        assertThat(ids).allSatisfy(id -> {
            var facts = audit.facts(id);
            assertThat(facts.charges()).as("order %d charges", id).isEqualTo(1);
            assertThat(facts.reservations()).as("order %d reservations", id).isEqualTo(1);
            assertThat(facts.labels()).as("order %d labels", id).isEqualTo(1);
            assertThat(facts.confirmations()).as("order %d emails", id).isEqualTo(1);
        });
        assertThat(audit.stock(sku)).isEqualTo(950);
    }
}
