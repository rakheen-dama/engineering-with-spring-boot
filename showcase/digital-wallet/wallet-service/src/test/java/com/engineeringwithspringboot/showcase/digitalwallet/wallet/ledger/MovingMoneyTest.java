package com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger;

import static com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Kind.CASH_OUT_GIVEN_BACK;
import static com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Kind.CASH_OUT_HOLD;
import static com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Kind.CASH_OUT_PAID;
import static com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Kind.CASH_OUT_RETURNED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Account;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.DatabaseErrors;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Held;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Together;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** One movement is one transaction: all of it, or none (the lesson's episodes 1, 2 and 9). */
class MovingMoneyTest extends LedgerTest {

    @Test
    void moneyGoesInAcrossAndOut() {
        var ada = person(10_000);
        var ben = person();

        var onHold = balance(Account.ON_HOLD);             // other tests' cash-outs

        var paid = pay(ada, ben, 3_000);

        assertThat(balance(ada)).isEqualTo(7_000);
        assertThat(balance(ben)).isEqualTo(3_000);
        assertThat(paid.entries()).containsExactly(new Posted.Entry(ada.id(), 1, -3_000), new Posted.Entry(ben.id(), 1, 3_000));

        outside(CASH_OUT_HOLD, ben, 2_000, "co_1");
        assertThat(balance(ben)).as("held, so it can't be spent").isEqualTo(1_000);
        outside(CASH_OUT_PAID, ben, 2_000, "co_1");
        assertThat(balance(ben)).isEqualTo(1_000);
        outside(CASH_OUT_RETURNED, ben, 2_000, "co_1");
        assertThat(balance(ben)).as("the bank sent it back").isEqualTo(3_000);

        outside(CASH_OUT_HOLD, ben, 500, "co_2");
        outside(CASH_OUT_GIVEN_BACK, ben, 500, "co_2");
        assertThat(balance(ben)).isEqualTo(3_000);
        assertThat(balance(Account.ON_HOLD)).as("nothing of his is left on hold").isEqualTo(onHold);
    }

    /** Killed when the entries and both balances are written and only the event and the commit are missing. */
    @Test
    void aKillInTheMiddleMovesNothingAndTheSameRequestWorksAfterwards() throws Exception {
        var ada = person(5_000);
        var ben = person();
        var key = key();

        try (var _ = Held.outbox()) {
            var killed = Together.start(1, i -> catchThrowable(() -> pay(ada, ben, 2_000, key)));
            Held.awaitWaiting(1);
            Held.killWaiting();
            assertThat(DatabaseErrors.unavailable(Together.results(killed).getFirst())).isTrue();
        }

        assertThat(balance(ada)).isEqualTo(5_000);
        assertThat(balance(ben)).isZero();
        assertThat(movements(ada)).isZero();

        assertThat(pay(ada, ben, 2_000, key).replayed()).isFalse();
        assertThat(balance(ada)).isEqualTo(3_000);
    }

    @Test
    void whoHasTooLittleIsToldHowMuchAndNothingIsWritten() {
        var ada = person(7_000);
        var ben = person();

        var refusal = catchThrowable(() -> pay(ada, ben, 7_001));

        assertThat(refusal).isInstanceOf(Refused.class).hasMessage("You have 70.00");
        assertThat(movements(ada)).isZero();
        assertThat(balance(ada)).isEqualTo(7_000);
    }

    /** The event of a transfer is the one in the contracts, and it is for the person who was paid. */
    @Test
    void theEventSaysWhoToTellAndWhen() throws Exception {
        var ada = person(1_000);
        var ben = person();
        var paid = ledger.post(Posting.transfer(ada, ben, 100, "lunch", new IdempotencyKey(ada.userId(), key())));

        var row = db.sql("SELECT message_key, payload FROM outbox WHERE payload::jsonb ->> 'movementId' = :id")
                .param("id", paid.movement().id()).query().singleRow();
        var json = JsonMapper.builder().build();
        var event = json.readTree((String) row.get("payload"));
        var example = json.readTree(Files.readString(Path.of("../contracts/events/examples/movement-transfer.json")));

        assertThat(row.get("message_key")).isEqualTo(ben.userId());
        assertThat(event.propertyNames()).containsExactlyInAnyOrderElementsOf(example.propertyNames());
        assertThat(event.get("userId").asString()).isEqualTo(ben.userId());
        assertThat(event.get("payer").get("handle").asString()).isEqualTo(ada.handle());
        assertThat(event.get("occurredAt").asString()).isEqualTo(paid.movement().createdAt().toString());
    }
}
