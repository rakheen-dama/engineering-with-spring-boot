package com.engineeringwithspringboot.postgres.profile;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class PartialPredicateMissingTest extends ActiveMemberContractTest {

    @Override
    protected String strategy() {
        return "partial-predicate-missing";
    }
}
