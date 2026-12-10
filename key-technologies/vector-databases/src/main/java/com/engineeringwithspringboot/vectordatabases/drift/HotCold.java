package com.engineeringwithspringboot.vectordatabases.drift;

import com.engineeringwithspringboot.vectordatabases.db.Query;
import com.engineeringwithspringboot.vectordatabases.points.Tables;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * New arrivals go to a small "hot" table with no vector index; the big "cold" table keeps its well-trained index.
 * A search asks both (the index for cold, an exact scan of hot) and merges by distance. Periodically, compaction folds
 * hot into cold and rebuilds the cold index: copy, rebuild, then forget, so no row is ever out of reach (a row in
 * both tables for a moment is merged by id).
 * <p>
 * The exact scan of hot costs a page read per ~5 rows per search: it only works while hot stays small, which is what
 * compaction is for.
 */
@Component("hot-cold")
class HotCold implements Ingest {

    private final JdbcClient jdbc;
    private final Tables tables;

    HotCold(JdbcClient jdbc, Tables tables) {
        this.jdbc = jdbc;
        this.tables = tables;
    }

    @Override
    public void reset() {
        tables.recreate("points_cold");
        tables.recreate("points_hot");
        jdbc.sql("INSERT INTO points_cold SELECT * FROM points WHERE cluster < ?").param(NEW_CLUSTERS_FROM).update();
        jdbc.sql("CREATE INDEX points_cold_embedding_ivf ON points_cold USING ivfflat (embedding vector_cosine_ops) WITH (lists = %d)"
                .formatted(LISTS)).update();
        tables.analyze("points_cold");
    }

    @Override
    public void addNewArrivals() {
        jdbc.sql("INSERT INTO points_hot SELECT * FROM points WHERE cluster >= ?").param(NEW_CLUSTERS_FROM).update();
        tables.analyze("points_hot");
    }

    @Override
    public void compact() {
        jdbc.sql("INSERT INTO points_cold SELECT * FROM points_hot ON CONFLICT (id) DO NOTHING").update();
        jdbc.sql("REINDEX INDEX CONCURRENTLY points_cold_embedding_ivf").update();
        jdbc.sql("DELETE FROM points_hot WHERE id IN (SELECT id FROM points_cold)").update();
        tables.analyze("points_cold");
        tables.analyze("points_hot");
    }

    @Override
    public Query nearest(String vector, int k) {
        return Query.of("""
                WITH q AS MATERIALIZED (SELECT ?::vector AS v)
                SELECT id FROM (
                    (SELECT id, embedding <=> (SELECT v FROM q) AS distance FROM points_cold
                     ORDER BY embedding <=> (SELECT v FROM q) LIMIT ?)
                    UNION ALL
                    (SELECT id, embedding <=> (SELECT v FROM q) AS distance FROM points_hot
                     ORDER BY embedding <=> (SELECT v FROM q) LIMIT ?)
                ) both_tiers
                GROUP BY id
                ORDER BY min(distance)
                LIMIT ?
                """, vector, k, k, k);
    }
}
