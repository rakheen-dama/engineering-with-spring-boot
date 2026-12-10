package com.engineeringwithspringboot.vectordatabases.filter;

import com.engineeringwithspringboot.vectordatabases.points.Tables;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * A B-tree on the filter column next to the HNSW index (pre-filtering). The planner estimates 100 rows for one seller
 * and chooses the B-tree: fetch those rows, compute 100 exact distances, sort. Exact, and cheap, because the filter is
 * selective. For a filter that keeps most rows the planner picks the HNSW scan instead.
 */
@Component("filter-index")
class FilterIndex implements FilteredSearch {

    private final JdbcClient jdbc;
    private final Tables tables;

    FilterIndex(JdbcClient jdbc, Tables tables) {
        this.jdbc = jdbc;
        this.tables = tables;
    }

    @Override
    public String table() {
        return "points_by_seller";
    }

    @Override
    public void build() {
        tables.recreate(table());
        jdbc.sql("INSERT INTO points_by_seller SELECT * FROM points").update();
        jdbc.sql("""
                CREATE INDEX points_by_seller_embedding_hnsw ON points_by_seller
                USING hnsw (embedding vector_cosine_ops) WITH (m = 16, ef_construction = 128)""").update();
        jdbc.sql("CREATE INDEX points_by_seller_seller ON points_by_seller (seller)").update();
        tables.analyze(table());
    }
}
