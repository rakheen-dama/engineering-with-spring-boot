package com.engineeringwithspringboot.newsaggregator.systemtests.ep05;

/**
 * ✅ Push first; a poll every 30 minutes catches what was lost and renews the lease before it ends.
 */
class PushWithFallbackTest extends PushContract {

    @Override
    protected String push() {
        return "push-fallback";
    }
}
