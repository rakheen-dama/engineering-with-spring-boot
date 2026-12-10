package com.engineeringwithspringboot.apidesign.access;

class RoleAndOwnerTest extends AccessContractTest {

    @Override
    protected String policy() {
        return "role-and-owner";
    }
}
