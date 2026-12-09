package com.engineeringwithspringboot.postgres.isolation;

class SerializableIsolationTest extends IsolationContractTest {

    @Override
    protected String strategy() {
        return "serializable";
    }
}
