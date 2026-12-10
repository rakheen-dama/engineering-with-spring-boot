package com.engineeringwithspringboot.datamodeling;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@DataModelingTest
class DataModelingApplicationTests {

    @Autowired JdbcClient jdbc;
    @Autowired com.datastax.oss.driver.api.core.CqlSession cassandra;

    @Test
    void connectsToTheSameVersionAsCompose() {
        assertThat(jdbc.sql("SHOW server_version").query(String.class).single()).startsWith("18.7");
        assertThat(cassandra.execute("SELECT release_version FROM system.local").one().getString(0)).isEqualTo("5.0.9");
    }
}
