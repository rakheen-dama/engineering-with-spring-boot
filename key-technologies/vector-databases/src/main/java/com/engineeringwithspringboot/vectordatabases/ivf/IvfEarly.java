package com.engineeringwithspringboot.vectordatabases.ivf;

import com.engineeringwithspringboot.vectordatabases.points.Tables;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * ❌ The index goes in with the schema, before any data, like every other index. k-means on an empty table has
 * nothing to learn from: the centroids are arbitrary, so neighbours end up filed under lists the query never probes.
 * Postgres says so ("ivfflat index created with little data"), as a NOTICE nobody reads.
 */
@Component("ivf-early")
class IvfEarly implements IvfBuild {

    private final JdbcClient jdbc;
    private final Tables tables;

    IvfEarly(JdbcClient jdbc, Tables tables) {
        this.jdbc = jdbc;
        this.tables = tables;
    }

    @Override
    public String table() {
        return "points_ivf_early";
    }

    @Override
    public void build() {
        tables.recreate(table());
        jdbc.sql("CREATE INDEX %s ON %s USING ivfflat (embedding vector_cosine_ops) WITH (lists = %d)"
                .formatted(index(), table(), LISTS)).update();
        jdbc.sql("INSERT INTO %s SELECT * FROM points".formatted(table())).update();
        tables.analyze(table());
    }
}
