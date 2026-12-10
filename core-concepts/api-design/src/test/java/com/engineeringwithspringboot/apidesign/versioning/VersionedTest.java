package com.engineeringwithspringboot.apidesign.versioning;

class VersionedTest extends VersioningContractTest {

    @Override
    protected String strategy() {
        return "versioned";
    }
}
