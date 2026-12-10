package com.engineeringwithspringboot.datamodeling;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@DataModelingTest
class DataModelingApplicationTests {

    @Autowired JdbcClient jdbc;

    @Test
    void connectsToTheSameVersionAsCompose() {
        assertThat(jdbc.sql("SHOW server_version").query(String.class).single()).startsWith("18.7");
    }
}
