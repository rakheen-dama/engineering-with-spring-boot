package com.engineeringwithspringboot.webhooks.systemtests.ep07;

/** ✅ The receiver records each webhook-id with its effect and skips one it has seen. */
class WebhookIdDedupeTest extends DuplicateContract {

    @Override
    protected String dedupe() {
        return "webhook-id";
    }
}
