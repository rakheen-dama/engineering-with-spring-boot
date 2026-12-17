package com.engineeringwithspringboot.topk.systemtests.ep11;

import org.junit.jupiter.api.Tag;

/**
 * ❌ Every view is its own record, and nothing tells a resend from new views: the views a failed request had already
 * sent, and every view of a request whose 202 was lost, are counted twice.
 */
@Tag("known-broken")
class IndependentSendsTest extends ResendContract {

    @Override
    String requests() {
        return "independent";
    }

    @Override
    String dedupe() {
        return "none";
    }
}
