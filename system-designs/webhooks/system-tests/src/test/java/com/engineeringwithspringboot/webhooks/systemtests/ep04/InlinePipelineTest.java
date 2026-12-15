package com.engineeringwithspringboot.webhooks.systemtests.ep04;

import org.junit.jupiter.api.Tag;

/** ❌ The consumer delivers before reading on: the slow endpoint holds every partition. */
@Tag("known-broken")
class InlinePipelineTest extends PipelineContract {

    @Override
    protected String pipeline() {
        return "inline";
    }
}
