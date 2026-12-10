package com.engineeringwithspringboot.apidesign;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@ApiDesignTest
class ApiDesignApplicationTests {

    @Autowired JdbcClient jdbc;
    @Test
    void connectsToTheSameVersionsAsCompose() {
        assertThat(jdbc.sql("SHOW server_version").query(String.class).single()).startsWith("18.7");
        assertThat(jdbc.sql("SHOW shared_preload_libraries").query(String.class).single())
                .contains("pg_stat_statements");
        assertThat(jdbc.sql("SELECT count(*) FROM tickets WHERE event_id = 1").query(Long.class).single())
                .isEqualTo(2_000);
    }
}
