package com.engineeringwithspringboot.digitalwallet.systemtests.ep11;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Infra;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemTest;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import java.sql.SQLException;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Episode 11: balance reads go to a streaming replica, and still read your own writes. The replica's replay is
 * paused (as when it lags), a transfer commits on the primary, and the payer reads their balance with the token the
 * transfer returned: they see the transfer. Reads with nothing to wait for stay on the replica.
 */
abstract class BalanceReadsContract extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        Infra.startReplica();
    }

    @Test
    void aBalanceReadRightAfterATransferSeesIt() throws SQLException {
        var payer = api.openAccount("payer");
        var payee = api.openAccount("payee");
        api.fund(payer, 5_000);

        replay("pause");
        try {
            var transfer = api.transfer(payer, payee, 1_000);
            assertThat(transfer.status()).as("%s", transfer).isEqualTo(201);
            var view = api.balanceView(payer, transfer.header("Wallet-Read-After"));
            assertThat(view.path("balance").asLong()).as("the payer's balance right after paying 1,000: %s", view)
                    .isEqualTo(4_000);
        } finally {
            replay("resume");
        }
    }

    @Test
    void readsWithNothingToWaitForAreServedByTheReplica() {
        var account = api.openAccount("reader");
        api.fund(account, 5_000);
        await().atMost(Duration.ofSeconds(5)).until(() -> api.balance(account) == 5_000);

        assertThat(api.balanceView(account, null).path("servedBy").asString()).isEqualTo("replica");
    }

    private void replay(String action) throws SQLException {
        try (var connection = system.connectReplica(system.database(Service.WALLET));
             var statement = connection.createStatement()) {
            statement.execute("SELECT pg_wal_replay_" + action + "()");
        }
    }
}
