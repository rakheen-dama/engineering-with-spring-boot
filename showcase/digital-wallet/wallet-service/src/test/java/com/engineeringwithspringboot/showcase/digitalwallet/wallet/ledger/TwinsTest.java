package com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger;

import static com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Kind.CASH_OUT_GIVEN_BACK;
import static com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Kind.CASH_OUT_HOLD;
import static com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Kind.CASH_OUT_PAID;
import static com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Kind.CASH_OUT_RETURNED;
import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Account;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Refused.Code;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Together;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * One request twice at the same moment: funding-service asked again because the wallet had stalled, and now both are here.
 * A step of a top-up or cash-out has two guards, its key and "each step once", and the twin may meet either first.
 */
class TwinsTest extends LedgerTest {

    private static final int ROUNDS = 25;
    private static final int COPIES = 8;

    @ParameterizedTest
    @EnumSource(Kind.class)
    void twinsAreOneMovementAndHearTheSame(Kind kind) {
        var ada = person(100_000);
        var ben = person();
        for (int round = 0; round < ROUNDS; round++) {
            var key = key();
            before(kind, ada, key);

            var answers = Together.run(COPIES, i -> kind == Kind.TRANSFER ? pay(ada, ben, 100, key)
                    : outside(kind, ada, 100, key));

            assertThat(answers).extracting(answer -> answer.movement().id()).as("round %d", round)
                    .containsOnly(answers.getFirst().movement().id());
            assertThat(answers).filteredOn(answer -> !answer.replayed()).as("made once").hasSize(1);
        }
    }

    /** Not twins: whoever comes second is told that the cash-out has ended the other way. */
    @ParameterizedTest
    @EnumSource(value = Kind.class, names = {"CASH_OUT_PAID", "CASH_OUT_GIVEN_BACK"})
    void theOtherOutcomeIsStillRefused(Kind first) {
        var ada = person(100_000);
        var other = first == CASH_OUT_PAID ? CASH_OUT_GIVEN_BACK : CASH_OUT_PAID;
        for (int round = 0; round < ROUNDS; round++) {
            var reference = key();
            before(first, ada, reference);

            var kinds = List.of(first, first, other, other);
            var answers = Together.run(kinds.size(), i -> {
                try {
                    return outside(kinds.get(i), ada, 100, reference).movement().id();
                } catch (Refused e) {
                    return e.code().key();
                }
            });

            assertThat(answers).filteredOn(answer -> answer.equals(Code.MOVEMENT_RECORDED.key())).hasSize(2);
            assertThat(answers).filteredOn(answer -> answer.startsWith("mv_")).hasSize(2).containsOnly(
                    answers.stream().filter(answer -> answer.startsWith("mv_")).findFirst().orElseThrow());
        }
    }

    /** What has to have happened already. */
    private void before(Kind kind, Account account, String reference) {
        if (kind == CASH_OUT_PAID || kind == CASH_OUT_GIVEN_BACK || kind == CASH_OUT_RETURNED) {
            outside(CASH_OUT_HOLD, account, 100, reference);
        }
        if (kind == CASH_OUT_RETURNED) {
            outside(CASH_OUT_PAID, account, 100, reference);
        }
    }
}
