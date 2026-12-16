package com.engineeringwithspringboot.digitalwallet.systemtests.ep06;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;

/** The notice is an outbox row in the transfer's transaction; Kafka carries it whenever notification-service is ready. */
class OutboxNotifyTest extends NotificationsContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.WALLET, "wallet.notifications", "outbox");
    }
}
