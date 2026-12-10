package com.engineeringwithspringboot.vectordatabases.models;

import com.engineeringwithspringboot.vectordatabases.catalog.Catalog;
import com.engineeringwithspringboot.vectordatabases.db.Query;
import com.engineeringwithspringboot.vectordatabases.db.Vectors;
import com.engineeringwithspringboot.vectordatabases.embed.BgeSmall;
import com.engineeringwithspringboot.vectordatabases.embed.Embedder;
import com.engineeringwithspringboot.vectordatabases.embed.MiniLm;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * ❌ One {@code embedding} column; the backfill overwrites each row's vector with the new model's. Both models make
 * 384 numbers of length 1, so {@code vector(384)} accepts them and every query still runs. But a query embedded with
 * the old model is compared with new-model vectors for every row already backfilled: distances between two unrelated
 * spaces. Halfway through, half the catalogue cannot be found, and nothing reports an error.
 */
@Component("in-place")
class InPlace implements ModelMigration {

    private final JdbcClient jdbc;
    private final Backfill backfill;
    private final MiniLm oldModel;
    private final BgeSmall newModel;
    private volatile Embedder reader;

    InPlace(JdbcClient jdbc, Backfill backfill, MiniLm oldModel, BgeSmall newModel) {
        this.jdbc = jdbc;
        this.backfill = backfill;
        this.oldModel = oldModel;
        this.newModel = newModel;
        this.reader = oldModel;
    }

    @Override
    public void reset() {
        jdbc.sql("DROP TABLE IF EXISTS catalog_in_place").update();
        jdbc.sql("CREATE TABLE catalog_in_place AS SELECT id, kind, code, name, embedding FROM catalog").update();
        jdbc.sql("ALTER TABLE catalog_in_place ADD PRIMARY KEY (id)").update();
        reader = oldModel;
    }

    @Override
    public void backfill(double fraction) {
        var vectors = backfill.vectors();
        int upTo = (int) Math.round(fraction * Catalog.items().size());
        for (int id = 1; id <= upTo; id++) {
            jdbc.sql("UPDATE catalog_in_place SET embedding = ?::vector WHERE id = ?")
                    .params(Vectors.literal(vectors.get(id - 1)), id).update();
        }
    }

    @Override
    public void cutOver() {
        reader = newModel;
    }

    @Override
    public Query search(String text, int k) {
        return Query.of("SELECT id, kind, code, name FROM catalog_in_place ORDER BY embedding <=> ?::vector LIMIT ?",
                Vectors.literal(reader.embed(text)), k);
    }
}
