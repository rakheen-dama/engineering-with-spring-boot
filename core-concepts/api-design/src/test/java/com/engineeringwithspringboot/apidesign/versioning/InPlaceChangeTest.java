package com.engineeringwithspringboot.apidesign.versioning;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class InPlaceChangeTest extends VersioningContractTest {

    @Override
    protected String strategy() {
        return "in-place";
    }
}
