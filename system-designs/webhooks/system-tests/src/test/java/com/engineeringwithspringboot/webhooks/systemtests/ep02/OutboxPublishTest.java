package com.engineeringwithspringboot.webhooks.systemtests.ep02;

/** ✅ The event is a row in the order's own transaction; the relay sends it whenever it can. */
class OutboxPublishTest extends PublishContract {

    @Override
    protected String publish() {
        return "outbox";
    }
}
