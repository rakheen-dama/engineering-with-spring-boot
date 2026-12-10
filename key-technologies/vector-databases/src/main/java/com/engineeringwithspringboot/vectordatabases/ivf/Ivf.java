package com.engineeringwithspringboot.vectordatabases.ivf;

import com.engineeringwithspringboot.vectordatabases.points.Tables;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Load first, then build: k-means sees the real data, so the lists follow its clusters. */
@Component("ivf")
class Ivf implements IvfBuild {

    private final JdbcClient jdbc;
    private final Tables tables;

    Ivf(JdbcClient jdbc, Tables tables) {
        this.jdbc = jdbc;
        this.tables = tables;
    }

    @Override
    public String table() {
        return "points_ivf";
    }

    @Override
    public void build() {
        tables.recreate(table());
        jdbc.sql("INSERT INTO %s SELECT * FROM points".formatted(table())).update();
        jdbc.sql("CREATE INDEX %s ON %s USING ivfflat (embedding vector_cosine_ops) WITH (lists = %d)"
                .formatted(index(), table(), LISTS)).update();
        tables.analyze(table());
    }
}
