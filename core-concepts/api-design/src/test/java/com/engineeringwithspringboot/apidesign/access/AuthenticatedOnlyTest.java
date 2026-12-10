package com.engineeringwithspringboot.apidesign.access;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class AuthenticatedOnlyTest extends AccessContractTest {

    @Override
    protected String policy() {
        return "authenticated-only";
    }
}
