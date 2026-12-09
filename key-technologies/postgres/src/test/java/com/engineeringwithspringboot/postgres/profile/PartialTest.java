package com.engineeringwithspringboot.postgres.profile;

class PartialTest extends ActiveMemberContractTest {

    @Override
    protected String strategy() {
        return "partial";
    }
}
