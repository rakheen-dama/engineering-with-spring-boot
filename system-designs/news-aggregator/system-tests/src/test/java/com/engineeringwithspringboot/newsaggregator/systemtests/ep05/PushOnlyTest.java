package com.engineeringwithspringboot.newsaggregator.systemtests.ep05;

import org.junit.jupiter.api.Tag;

/**
 * ❌ Once subscribed, never polled and never renewed: a lost push is a lost article, and after the lease ends the
 * publisher goes silent.
 */
@Tag("known-broken")
class PushOnlyTest extends PushContract {

    @Override
    protected String push() {
        return "push-only";
    }
}
