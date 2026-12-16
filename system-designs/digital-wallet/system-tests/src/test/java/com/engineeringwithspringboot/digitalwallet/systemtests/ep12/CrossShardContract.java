package com.engineeringwithspringboot.digitalwallet.systemtests.ep12;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Db;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.Http;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemTest;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Episode 12, the capstone: the ledger split by user over four shards (databases). A transfer between shards can't
 * be one local transaction. If the service "crashes" halfway, no money is lost (it arrives, or comes back) and the
 * payer can go on paying meanwhile. A transfer to a frozen account comes back to the payer. A transfer within one
 * shard stays one local transaction.
 */
abstract class CrossShardContract extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.WALLET, "wallet.shards", 4);
    }

    @Test
    void aCrashMidTransferLosesNoMoneyAndLocksNobodyOut() {
        var alice = accountOn(0, "alice");
        var bob = accountOn(1, "bob");
        var carol = accountOn(0, "carol");
        api.fund(alice, 5_000);

        seams.crash("CROSS_SHARD_MIDWAY");
        var crashed = api.transfer(alice, bob, 2_000);
        seams.disarm("CROSS_SHARD_MIDWAY");
        var next = api.transfer(alice, carol, 1_000);

        assertThat(next.status()).as("alice pays carol right after the crash (%s): %s", crashed, next).isEqualTo(201);
        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(100)).untilAsserted(() -> {
            assertThat(api.balance(alice) + api.balance(bob) + api.balance(carol))
                    .as("alice %s + bob %s + carol %s", api.balance(alice), api.balance(bob), api.balance(carol))
                    .isEqualTo(5_000);
            assertThat(books.ledger().path("dueBetweenShards").asLong()).as("money between shards").isZero();
        });
        books.assertLedgerAddsUp();
    }

    /** The payer is frozen too (after funding): a freeze stops new money coming in, not their own coming back. */
    @Test
    void aTransferToAFrozenAccountComesBack() {
        var alice = accountOn(0, "alice");
        var dan = accountOn(2, "dan");
        api.fund(alice, 3_000);
        freeze(dan);
        freeze(alice);

        var transfer = api.transfer(alice, dan, 1_000);

        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(100)).untilAsserted(() -> {
            assertThat(api.balance(alice)).as("alice after paying a frozen account (%s)", transfer).isEqualTo(3_000);
            assertThat(books.ledger().path("dueBetweenShards").asLong()).as("money between shards").isZero();
        });
        assertThat(api.balance(dan)).isZero();
        books.assertLedgerAddsUp();
    }

    @Test
    void aSameShardTransferIsOneLocalTransaction() {
        var erin = accountOn(3, "erin");
        var frank = accountOn(3, "frank");
        api.fund(erin, 2_000);
        var before = crossShardTransfers();

        var transfer = api.transfer(erin, frank, 500);

        assertThat(transfer.status()).as("%s", transfer).isEqualTo(201);
        assertThat(api.balance(frank)).isEqualTo(500);
        assertThat(crossShardTransfers()).as("cross-shard transfers recorded on any shard").isEqualTo(before);
    }

    private void freeze(String account) {
        Http.post(system.uri(Service.WALLET).resolve("/internal/accounts/" + account + "/freeze"), Map.of(), Map.of()).ok();
    }

    /** A new user whose account lands on {@code shard} (users are placed by a hash of their id). */
    private String accountOn(int shard, String prefix) {
        for (int i = 0; i < 200; i++) {
            var account = api.open(prefix + "-" + UUID.randomUUID(), false);
            if (account.path("shard").asInt() == shard) {
                return account.path("id").asString();
            }
        }
        throw new IllegalStateException("no user landed on shard " + shard);
    }

    private long crossShardTransfers() {
        long total = 0;
        for (int n = 0; n < system.shards(); n++) {
            total += Long.parseLong(Db.query(system.walletShard(n), "SELECT count(*) FROM shard_transfers"));
        }
        return total;
    }
}
