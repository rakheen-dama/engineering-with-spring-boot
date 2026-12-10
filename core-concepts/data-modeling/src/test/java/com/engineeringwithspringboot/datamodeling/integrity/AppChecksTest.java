package com.engineeringwithspringboot.datamodeling.integrity;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class AppChecksTest extends IntegrityContractTest {

    @Override
    protected String strategy() {
        return "app-checks";
    }
}
