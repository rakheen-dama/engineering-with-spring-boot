package com.engineeringwithspringboot.digitalwallet.systemtests.ep06;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Concurrently;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.Db;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemTest;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * Episode 6: notifications are fire-and-forget; money movement never waits for them. With notification-service
 * stopped, transfers still complete, and once it is back each transfer is notified exactly once. With it slow (a
 * notification held), another transfer into the same account goes through meanwhile, and no session waits on a lock.
 */
abstract class NotificationsContract extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
    }

    @Test
    void transfersCompleteWhileNotificationServiceIsDownAndAreNotifiedOnceItIsBack() {
        var payer = api.openAccount("payer");
        var payee = api.openAccount("payee");
        api.fund(payer, 5_000);

        system.stop(Service.NOTIFICATION);
        var ids = new ArrayList<String>();
        var statuses = new ArrayList<Integer>();
        try {
            for (int i = 0; i < 3; i++) {
                var response = api.transfer(payer, payee, 1_000);
                statuses.add(response.status());
                if (response.status() == 201) {
                    ids.add(response.json().path("transactionId").asString());
                }
            }
        } finally {
            system.start(Service.NOTIFICATION);
        }

        assertThat(statuses).as("transfers while notification-service was down").containsOnly(201);
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(200)).untilAsserted(() -> {
            var received = new HashSet<String>();
            api.notifications(payee).forEach(n -> received.add(n.path("transactionId").asString()));
            assertThat(received).containsExactlyInAnyOrderElementsOf(ids);
        });
        books.assertLedgerAddsUp();
    }

    @Test
    void aSlowNotificationHoldsUpNoOtherTransfer() throws Exception {
        var first = api.openAccount("first");
        var second = api.openAccount("second");
        var payee = api.openAccount("payee");
        api.fund(first, 5_000);
        api.fund(second, 5_000);
        await().atMost(Duration.ofSeconds(20)).until(() -> api.notifications(second).size() == 1);

        var hold = seams.hold("BEFORE_STORE");
        try {
            var slow = Concurrently.start(1, i -> api.transfer(first, payee, 1_000));
            await().atMost(Duration.ofSeconds(10)).until(() -> hold.held() >= 1);
            var meanwhile = Concurrently.start(1, i -> api.transfer(second, payee, 1_000));
            await().atMost(Duration.ofMillis(1_500)).pollDelay(Duration.ofMillis(300))
                    .until(() -> meanwhile.getFirst().isDone() || Db.lockWaiters(system.database(Service.WALLET)) > 0);
            var waiters = Db.lockWaiters(system.database(Service.WALLET));
            assertThat(waiters).as("sessions waiting for a row lock while a notification is held").isZero();
            assertThat(meanwhile.getFirst().get(5, TimeUnit.SECONDS).status())
                    .as("a transfer into the same account while a notification is held").isEqualTo(201);
            seams.release("BEFORE_STORE");
            assertThat(slow.getFirst().get(10, TimeUnit.SECONDS).status()).isEqualTo(201);
        } finally {
            seams.release("BEFORE_STORE");
        }
        books.assertLedgerAddsUp();
    }
}
