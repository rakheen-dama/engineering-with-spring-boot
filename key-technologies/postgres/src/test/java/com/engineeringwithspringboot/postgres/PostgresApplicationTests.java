package com.engineeringwithspringboot.postgres;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@PostgresIntegrationTest
class PostgresApplicationTests {

    @Autowired JdbcClient jdbc;

    @Test
    void connectsToTheSameVersionsAsCompose() {
        assertThat(jdbc.sql("SHOW server_version").query(String.class).single()).startsWith("18.1");
        assertThat(jdbc.sql("SELECT postgis_lib_version()").query(String.class).single()).isEqualTo("3.6.1");
        assertThat(jdbc.sql("SHOW max_connections").query(String.class).single()).isEqualTo("30");
    }
}
