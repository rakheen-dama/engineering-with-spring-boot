package com.engineeringwithspringboot.digitalwallet.systemtests.ep06;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Tag;

/** ❌ The notification call runs inside the transfer: notification-service down fails transfers, slow holds their locks. */
@Tag("known-broken")
class InlineNotifyTest extends NotificationsContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.WALLET, "wallet.notifications", "inline");
    }
}
