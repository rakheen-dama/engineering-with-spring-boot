package com.engineeringwithspringboot.newsaggregator.systemtests.ep06;

import org.junit.jupiter.api.Tag;

/**
 * ❌ An article is its link, as it arrived, and a link seen before is skipped: one story found by push and by poll
 * is two articles, and a correction comes under a link already seen, so the old headline stays.
 */
@Tag("known-broken")
class PerDiscoveryTest extends IdentityContract {

    @Override
    protected String identity() {
        return "per-discovery";
    }
}
