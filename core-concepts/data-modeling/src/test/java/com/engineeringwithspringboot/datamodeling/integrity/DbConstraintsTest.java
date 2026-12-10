package com.engineeringwithspringboot.datamodeling.integrity;

class DbConstraintsTest extends IntegrityContractTest {

    @Override
    protected String strategy() {
        return "db-constraints";
    }
}
