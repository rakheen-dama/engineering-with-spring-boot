package com.engineeringwithspringboot.contention.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.contention.ContentionIntegrationTest;
import com.engineeringwithspringboot.contention.Race;
import java.time.Duration;
import java.util.Map;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * The unit-pool contract (episode 9). A small pool cap forces many refills, so the
 * refill path gets exercised as hard as the happy path.
 */
@ContentionIntegrationTest
@TestPropertySource(properties = "contention.unit-pool.cap=" + InventoryContractTest.POOL_CAP)
abstract class InventoryContractTest {

    static final int POOL_CAP = 25;
    static final Duration CHECKOUT = Duration.ofMinutes(10);

    @Autowired
    Map<String, InventoryStrategy> strategies;

    @Autowired
    InventoryItems items;

    protected abstract String strategy();

    InventoryStrategy subject() {
        return strategies.get(strategy());
    }

    @Test
    void flashSaleReservesExactlyWhatIsInStock() throws Exception {
        int stock = 300;
        long itemId = items.create("hoodie", stock);

        var outcomes = Race.run(1_000, i -> subject().reserve(itemId, "user-" + i, 1, CHECKOUT));

        var holdIds = Race.values(outcomes).stream()
                .filter(r -> r instanceof ReserveResult.Reserved)
                .map(r -> ((ReserveResult.Reserved) r).holdId())
                .toList();
        var afterReserve = items.stats(itemId);
        System.out.printf("[%s] reserved=%d failures=%d stats=%s%n",
                strategy(), holdIds.size(), Race.failures(outcomes), afterReserve);

        var claims = Race.run(holdIds.size(), i -> subject().claim(holdIds.get(i)));
        var afterClaim = items.stats(itemId);

        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(holdIds).as("reservations granted (oversell if more, undersell if fewer)").hasSize(stock);
            softly.assertThat(afterReserve.activelyHeld()).as("units held after the rush").isEqualTo(stock);
            softly.assertThat(afterReserve.poolRows()).as("pool never exceeds its cap").isLessThanOrEqualTo(POOL_CAP);
            softly.assertThat(Race.failures(outcomes)).as("unexpected errors while reserving").isZero();
            softly.assertThat(Race.values(claims)).as("every hold claims once").allMatch(Boolean::booleanValue);
            softly.assertThat(afterClaim.onHand()).as("ledger after claiming everything").isZero();
            softly.assertThat(afterClaim.claimedUnits()).isEqualTo(stock);
        });
    }

    @Test
    void anAbandonedCheckoutGivesItsUnitsBack() throws Exception {
        long itemId = items.create("last one", 1);

        var alice = subject().reserve(itemId, "alice", 1, Duration.ofMillis(300));
        assertThat(alice).isInstanceOf(ReserveResult.Reserved.class);
        assertThat(subject().reserve(itemId, "bob", 1, CHECKOUT)).isInstanceOf(ReserveResult.OutOfStock.class);

        Thread.sleep(700);   // alice closed her laptop. Nothing fires. The deadline just passes.

        assertThat(subject().reserve(itemId, "bob", 1, CHECKOUT)).isInstanceOf(ReserveResult.Reserved.class);
        assertThat(subject().claim(((ReserveResult.Reserved) alice).holdId())).as("expired hold can't be claimed").isFalse();
    }

    @Test
    void releasedUnitsAreAvailableImmediately() {
        long itemId = items.create("returned", 1);

        var alice = (ReserveResult.Reserved) subject().reserve(itemId, "alice", 1, CHECKOUT);
        assertThat(subject().release(alice.holdId())).isTrue();

        assertThat(subject().reserve(itemId, "bob", 1, CHECKOUT)).isInstanceOf(ReserveResult.Reserved.class);
    }

    @Test
    void aHoldIsClaimedAtMostOnce() throws Exception {
        long itemId = items.create("double click", 5);
        long holdId = ((ReserveResult.Reserved) subject().reserve(itemId, "alice", 2, CHECKOUT)).holdId();

        var claims = Race.run(20, i -> subject().claim(holdId));

        assertThat(Race.values(claims).stream().filter(Boolean::booleanValue).count()).isEqualTo(1);
        assertThat(items.stats(itemId).onHand()).isEqualTo(3);
    }

    @Test
    void multiUnitReservationsRespectStock() {
        long itemId = items.create("bundle", 5);

        assertThat(subject().reserve(itemId, "alice", 3, CHECKOUT)).isInstanceOf(ReserveResult.Reserved.class);
        assertThat(subject().reserve(itemId, "bob", 3, CHECKOUT)).isInstanceOf(ReserveResult.OutOfStock.class);
        assertThat(subject().reserve(itemId, "bob", 2, CHECKOUT)).isInstanceOf(ReserveResult.Reserved.class);
    }
}
