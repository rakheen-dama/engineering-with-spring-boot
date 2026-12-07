package com.engineeringwithspringboot.longrunningtasks.idempotent;

import org.junit.jupiter.api.Tag;

/** Expected to FAIL (episode 5): the key is ignored. Three jobs, three renders, three notifications. */
@Tag("known-broken")
class DlqDuplicateTest extends DuplicateContractTest {

    @Override
    protected String strategyKey() {
        return "dlq";
    }
}
