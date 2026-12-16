package com.engineeringwithspringboot.digitalwallet.systemtests.ep10;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Concurrently;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.Db;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemTest;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Episode 10: a hot account (a merchant everyone pays). Eight customers pay it at once, and each transfer is held
 * once it has every lock it needs: no transfer may be left waiting for another's lock (Postgres reports sessions
 * waiting on a lock in {@code pg_stat_activity}). Then everything completes, the merchant holds the sum, and it can
 * spend all of it.
 */
abstract class HotAccountContract extends SystemTest {

    private static final int PAYERS = 8;   // the merchant's sub-accounts (wallet.hot-account-slots)

    @Override
    protected void configure(SystemUnderTest.Builder system) {
    }

    @Test
    void concurrentPaymentsIntoAHotAccountDoNotQueueOnIt() {
        var merchant = api.openHotAccount("merchant");
        var payers = new String[PAYERS];
        for (int i = 0; i < PAYERS; i++) {
            payers[i] = api.openAccount("customer");
            api.fund(payers[i], 1_000);
        }

        var hold = seams.hold("AFTER_LOCKS");
        int held, waiting;
        try {
            var payments = Concurrently.start(PAYERS, i -> api.transfer(payers[i], merchant, 500));
            var database = system.database(Service.WALLET);
            await().atMost(Duration.ofSeconds(2)).pollInterval(Duration.ofMillis(20))
                    .until(() -> hold.held() + Db.lockWaiters(database) == PAYERS);
            held = hold.held();
            waiting = Db.lockWaiters(database);
            seams.release("AFTER_LOCKS");
            assertThat(Concurrently.await(payments)).allMatch(r -> r.status() == 201);
        } finally {
            seams.release("AFTER_LOCKS");
        }

        assertThat(waiting).as("payments waiting for a row lock while %s held theirs", held).isZero();
        await().atMost(Duration.ofSeconds(5)).until(() -> api.balance(merchant) == PAYERS * 500);
        books.assertLedgerAddsUp();
    }

    @Test
    void aHotAccountCanSpendEverythingItReceived() {
        var merchant = api.openHotAccount("merchant");
        var supplier = api.openAccount("supplier");
        for (int i = 0; i < PAYERS; i++) {
            var payer = api.openAccount("customer");
            api.fund(payer, 1_000);
            api.transfer(payer, merchant, 1_000).ok();
        }
        await().atMost(Duration.ofSeconds(5)).until(() -> api.balance(merchant) == PAYERS * 1_000);

        var paySupplier = api.transfer(merchant, supplier, PAYERS * 1_000);

        assertThat(paySupplier.status()).as("%s", paySupplier).isEqualTo(201);
        assertThat(api.balance(merchant)).isZero();
        books.assertLedgerAddsUp();
    }
}
