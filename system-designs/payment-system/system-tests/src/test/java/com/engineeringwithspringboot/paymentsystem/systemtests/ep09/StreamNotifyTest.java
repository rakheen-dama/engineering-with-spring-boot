package com.engineeringwithspringboot.paymentsystem.systemtests.ep09;

/**
 * webhook-service turns the change stream into stored deliveries and retries each, backing off, until the shop
 * answers.
 */
class StreamNotifyTest extends NotificationContract {

    @Override
    protected String option() {
        return "stream";
    }
}
