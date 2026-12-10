package com.engineeringwithspringboot.vectordatabases.points;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Small helpers for the strategies that build their own copy of the points. */
@Component
public class Tables {

    private final JdbcClient jdbc;

    public Tables(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public boolean exists(String table) {
        return jdbc.sql("SELECT to_regclass(?) IS NOT NULL").param(table).query(Boolean.class).single();
    }

    /** An empty table shaped like {@code points}: same columns and primary key, no vector index. */
    public void recreate(String table) {
        jdbc.sql("DROP TABLE IF EXISTS " + table).update();
        jdbc.sql("CREATE TABLE " + table + " (LIKE points INCLUDING DEFAULTS INCLUDING CONSTRAINTS)").update();
        jdbc.sql("ALTER TABLE " + table + " ADD PRIMARY KEY (id)").update();
    }

    public void analyze(String table) {
        jdbc.sql("ANALYZE " + table).update();
    }
}
