package com.engineeringwithspringboot.postgres.replication;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Failover. Three payments replicate normally. Then the standby is cut off, five more payments are sent, the
 * primary is killed with SIGKILL, and the standby is promoted. Every payment the client was given an id for
 * must be on the new primary.
 */
public abstract class LedgerContractTest {

    static final int BEFORE_CUT = 3;
    static final int DURING_CUT = 5;

    ReplicatedPostgres pair;

    protected abstract Ledger strategy(JdbcClient primary, PlatformTransactionManager transactions);

    @BeforeEach
    void startPair() {
        pair = new ReplicatedPostgres().start();
    }

    @AfterEach
    void stopPair() {
        if (pair != null) pair.close();
    }

    @Test
    void everyAcknowledgedPaymentSurvivesFailover() throws Exception {
        var ledger = strategy(pair.primary(), new DataSourceTransactionManager(pair.primaryDataSource()));
        var acknowledged = new ArrayList<Long>();
        for (int i = 0; i < BEFORE_CUT; i++) acknowledged.add(ledger.record(1_000));
        pair.awaitReplayed();

        pair.cutStandbyOff();
        long waiting = -1;
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var during = new ArrayList<Future<Long>>();
            try {
                for (int i = 0; i < DURING_CUT; i++) during.add(executor.submit(() -> ledger.record(2_000)));
                // Each payment is either acknowledged, or its COMMIT is waiting for the standby.
                await().atMost(Duration.ofSeconds(30)).until(() -> done(during) + pair.waitingForStandby() == DURING_CUT);
                waiting = pair.waitingForStandby();
                // Otherwise a strategy whose writes all fail would pass on the three earlier payments alone.
                assertThat(during.stream().filter(p -> p.state() == Future.State.FAILED).map(Future::exceptionNow).toList())
                        .as("payments that failed before the primary was killed").isEmpty();
            } finally {
                pair.killPrimary(); // also frees commits stuck in SyncRep, so closing the executor cannot hang
            }
            for (var payment : during) {
                try {
                    acknowledged.add(payment.get(30, TimeUnit.SECONDS));
                } catch (ExecutionException connectionLost) {
                    // Never acknowledged: the client was not told it is stored.
                }
            }
        }
        pair.promoteStandby();

        List<Long> survived = pair.replica().sql("SELECT id FROM payments").query(Long.class).list();
        assertThat(survived)
                .as("payments on the promoted standby; acknowledged: %s; commits that were waiting for the standby (SyncRep): %d",
                        acknowledged, waiting)
                .containsAll(acknowledged);
    }

    private static long done(List<Future<Long>> payments) {
        return payments.stream().filter(Future::isDone).count();
    }
}
