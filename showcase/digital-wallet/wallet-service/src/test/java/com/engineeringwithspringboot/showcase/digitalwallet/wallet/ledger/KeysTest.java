package com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.DatabaseErrors;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Held;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Refused.Code;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Together;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The same request twice, and whose key a key is (the lesson's episode 5, and the plan's gap 2). */
class KeysTest extends LedgerTest {

    @Test
    void aRepeatGetsTheFirstAnswerAndMovesNothing() {
        var ada = person(5_000);
        var ben = person();
        var key = key();

        var first = pay(ada, ben, 1_000, key);
        var repeat = pay(ada, ben, 1_000, key);

        assertThat(first.replayed()).isFalse();
        assertThat(repeat.replayed()).isTrue();
        assertThat(repeat.movement()).isEqualTo(first.movement());
        assertThat(balance(ada)).isEqualTo(4_000);
    }

    @Test
    void fiveCopiesAtOnceMoveTheMoneyOnceAndNoneFails() throws Exception {
        var ada = person(5_000);
        var ben = person();
        var key = key();

        List<Posted> answers;
        try (var held = Held.row(ada)) {
            var requests = Together.start(5, i -> pay(ada, ben, 1_000, key));
            Held.awaitWaiting(5);                       // one for Ada's row, four for the key
            held.release();
            answers = Together.results(requests);
        }

        assertThat(answers).filteredOn(Posted::replayed).hasSize(4);
        assertThat(answers).extracting(a -> a.movement().id()).containsOnly(answers.getFirst().movement().id());
        assertThat(balance(ada)).isEqualTo(4_000);
    }

    @Test
    void aKeyStandsForOneRequest() {
        var ada = person(5_000);
        var ben = person();
        var key = key();
        pay(ada, ben, 1_000, key);

        assertRefused(Code.IDEMPOTENCY_KEY_REUSED, () -> pay(ada, ben, 2_000, key));
        assertRefused(Code.IDEMPOTENCY_KEY_REUSED, () -> pay(ada, person(), 1_000, key));
        assertThat(balance(ada)).isEqualTo(4_000);
    }

    @Test
    void aRefusedRequestLeavesItsKeyFree() {
        var ada = person(500);
        var ben = person();
        var key = key();
        assertRefused(Code.INSUFFICIENT_FUNDS, () -> pay(ada, ben, 1_000, key));

        topUp(ada, 500);

        assertThat(pay(ada, ben, 1_000, key).replayed()).isFalse();
    }

    @Test
    void twoPeopleMayChooseTheSameKey() {
        var ada = person(1_000);
        var ben = person(1_000);
        var cafe = person();
        var key = key();

        assertThat(pay(ada, cafe, 100, key).replayed()).isFalse();
        assertThat(pay(ben, cafe, 100, key).replayed()).isFalse();
        assertThat(balance(cafe)).isEqualTo(200);
    }

    /** Somebody sends a transfer under the key funding-service will use for their top-up. Their card has been charged. */
    @Test
    void nobodyCanUseUpTheKeyOfATopUp() {
        var ada = person(1_000);
        var ben = person();

        pay(ada, ben, 100, "top-up:tu_soon");
        var credited = outside(Kind.TOP_UP, ada, 2_500, "tu_soon");

        assertThat(credited.replayed()).isFalse();
        assertThat(balance(ada)).isEqualTo(3_400);
    }

    /** The plan's unchecked claim: the wait for another request's key ends after lock_timeout (1.5 s), not later. */
    @Test
    void theWaitForAnotherRequestsKeyIsBounded() throws Exception {
        var ada = person(5_000);
        var ben = person();
        var key = key();

        try (var _ = Held.key(ada.userId(), key)) {          // another request with this key, still at work
            var started = System.nanoTime();
            var copy = catchThrowable(() -> pay(ada, ben, 1_000, key));
            var waited = Duration.ofNanos(System.nanoTime() - started);

            System.out.printf("waited %d ms for another request's key%n", waited.toMillis());
            assertThat(copy).rootCause().hasMessageContaining("due to lock timeout");
            assertThat(DatabaseErrors.tooSlow(copy)).as("answered 503 busy").isTrue();
            assertThat(waited).isBetween(Duration.ofMillis(1_400), Duration.ofMillis(2_500));
        }
        assertThat(pay(ada, ben, 1_000, key).replayed()).as("that request came to nothing").isFalse();
        assertThat(balance(ada)).isEqualTo(4_000);
    }
}
