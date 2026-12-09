package com.engineeringwithspringboot.postgres.connections;

import com.engineeringwithspringboot.postgres.PgBouncerProperties;
import org.springframework.beans.factory.annotation.Autowired;

class PgBouncerInstancesTest extends InstancesContractTest {

    @Autowired PgBouncerProperties pgbouncer;

    @Override
    protected String jdbcUrl() {
        return pgbouncer.url();
    }
}
