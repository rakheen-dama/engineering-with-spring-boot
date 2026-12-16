package com.engineeringwithspringboot.newsaggregator.systemtests.ep06;

/** ✅ An article is its publisher's guid (else its link without tracking parameters); seeing it again updates it. */
class CanonicalTest extends IdentityContract {

    @Override
    protected String identity() {
        return "canonical";
    }
}
