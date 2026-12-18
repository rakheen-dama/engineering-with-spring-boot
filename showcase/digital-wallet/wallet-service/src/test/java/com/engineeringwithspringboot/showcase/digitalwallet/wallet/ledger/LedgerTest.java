package com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Account;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Accounts;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.WalletTest;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** What the ledger's tests share. After each of them the books add up, whatever it did. */
abstract class LedgerTest extends WalletTest {

    @Autowired
    Ledger ledger;

    @Autowired
    Accounts accounts;

    @Autowired
    JdbcClient db;

    Account person() {
        return accounts.open(Account.Kind.PERSON, handle(), "Somebody").orElseThrow();
    }

    Account person(long amount) {
        var person = person();
        topUp(person, amount);
        return person;
    }

    Account shop() {
        return accounts.open(Account.Kind.SHOP, handle(), "A shop").orElseThrow();
    }

    private static String handle() {
        return "t-" + UUID.randomUUID().toString().substring(0, 18);
    }

    static String key() {
        return UUID.randomUUID().toString();
    }

    Posted topUp(Account account, long amount) {
        return outside(Kind.TOP_UP, account, amount, "tu_" + key());
    }

    /** As funding-service asks, with a key made from the step. */
    Posted outside(Kind kind, Account account, long amount, String reference) {
        return ledger.post(Posting.outside(kind, account, amount, reference,
                new IdempotencyKey(IdempotencyKey.FUNDING, kind.key().replace('_', '-') + ":" + reference)));
    }

    Posted pay(Account from, Account to, long amount) {
        return pay(from, to, amount, key());
    }

    Posted pay(Account from, Account to, long amount, String key) {
        return ledger.post(Posting.transfer(from, to, amount, null, new IdempotencyKey(from.userId(), key)));
    }

    /** The movement's id, or the code it was refused with. */
    String tryToPay(Account from, Account to, long amount) {
        try {
            return pay(from, to, amount).movement().id();
        } catch (Refused e) {
            return e.code().key();
        }
    }

    long balance(Account account) {
        return db.sql("SELECT sum(amount) FROM balances WHERE account_id = :id").param("id", account.id())
                .query(Long.class).single();
    }

    long movements(Account from) {
        return db.sql("SELECT count(*) FROM movements WHERE from_account = :id").param("id", from.id())
                .query(Long.class).single();
    }

    static void assertRefused(Refused.Code code, org.assertj.core.api.ThrowableAssert.ThrowingCallable request) {
        var refusal = catchThrowable(request);
        assertThat(refusal).isInstanceOf(Refused.class);
        assertThat(((Refused) refusal).code()).isEqualTo(code);
    }

    @AfterEach
    void theBooksAddUp() {
        assertThat(db.sql("""
                SELECT m.id FROM movements m LEFT JOIN entries e ON e.movement_id = m.id
                GROUP BY m.id HAVING count(e.amount) < 2 OR sum(e.amount) <> 0""").query(String.class).list())
                .as("movements whose entries don't cancel out").isEmpty();
        assertThat(db.sql("""
                SELECT b.account_id FROM balances b
                LEFT JOIN (SELECT account_id, part, sum(amount) AS total FROM entries GROUP BY 1, 2) e
                       ON e.account_id = b.account_id AND e.part = b.part
                WHERE b.amount <> coalesce(e.total, 0)""").query(String.class).list())
                .as("balances that aren't the sum of their entries").isEmpty();
        assertThat(db.sql("SELECT sum(amount) FROM balances").query(Long.class).single()).as("all money").isZero();
        assertThat(db.sql("SELECT count(*) FROM movements m WHERE NOT EXISTS (SELECT 1 FROM outbox o "
                + "WHERE o.payload::jsonb ->> 'movementId' = m.id)").query(Long.class).single())
                .as("movements nobody would hear of").isZero();
    }
}
