package com.engineeringwithspringboot.longrunningtasks.acceptance;

import org.junit.jupiter.api.Tag;

/**
 * Expected to FAIL (episode 1): the client gives up after 2 s and retries; the server finishes
 * both renders anyway. Two jobs, two renders, two notifications, and the user never saw an answer.
 */
@Tag("known-broken")
class SyncAcceptanceTest extends AcceptanceContractTest {

    @Override
    protected String strategyKey() {
        return "sync";
    }
}
