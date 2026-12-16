package com.engineeringwithspringboot.paymentsystem.systemtests.ep09;

import org.junit.jupiter.api.Tag;

/**
 * ❌ payment-service has webhook-service post to the shop inside the charge, once. The shop was down: the 503 is
 * logged and the notification is gone.
 */
@Tag("known-broken")
class InRequestNotifyTest extends NotificationContract {

    @Override
    protected String option() {
        return "in-request";
    }
}
