package com.engineeringwithspringboot.kafka.groups;

class GroupPerServiceTest extends GroupLayoutContractTest {

    @Override
    protected String strategy() {
        return "group-per-service";
    }
}
