package com.engineeringwithspringboot.apidesign.access;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class RoleOnlyTest extends AccessContractTest {

    @Override
    protected String policy() {
        return "role-only";
    }
}
