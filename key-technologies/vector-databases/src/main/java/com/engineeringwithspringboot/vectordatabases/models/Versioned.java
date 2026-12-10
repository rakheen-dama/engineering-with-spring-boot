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
 * One column per model, named after it. The backfill fills the new column while the reader keeps querying the old
 * one with the old model; the reader cuts over only when no row is missing a new vector, and switches column and
 * model together. Afterwards the old column can be dropped. (Each column would get its own vector index; the 4,800-row
 * catalogue is small enough to scan.)
 */
@Component("versioned")
class Versioned implements ModelMigration {

    private final JdbcClient jdbc;
    private final Backfill backfill;
    private final MiniLm oldModel;
    private final BgeSmall newModel;
    private volatile Embedder reader;

    Versioned(JdbcClient jdbc, Backfill backfill, MiniLm oldModel, BgeSmall newModel) {
        this.jdbc = jdbc;
        this.backfill = backfill;
        this.oldModel = oldModel;
        this.newModel = newModel;
        this.reader = oldModel;
    }

    @Override
    public void reset() {
        jdbc.sql("DROP TABLE IF EXISTS catalog_versioned").update();
        jdbc.sql("""
                CREATE TABLE catalog_versioned AS
                SELECT id, kind, code, name, embedding AS embedding_minilm, NULL::vector(384) AS embedding_bge
                FROM catalog""").update();
        jdbc.sql("ALTER TABLE catalog_versioned ADD PRIMARY KEY (id)").update();
        reader = oldModel;
    }

    @Override
    public void backfill(double fraction) {
        var vectors = backfill.vectors();
        int upTo = (int) Math.round(fraction * Catalog.items().size());
        for (int id = 1; id <= upTo; id++) {
            jdbc.sql("UPDATE catalog_versioned SET embedding_bge = ?::vector WHERE id = ?")
                    .params(Vectors.literal(vectors.get(id - 1)), id).update();
        }
    }

    @Override
    public void cutOver() {
        long missing = jdbc.sql("SELECT count(*) FROM catalog_versioned WHERE embedding_bge IS NULL")
                .query(Long.class).single();
        if (missing > 0) throw new IllegalStateException(missing + " items have no " + newModel.model() + " vector yet");
        reader = newModel;
    }

    @Override
    public Query search(String text, int k) {
        var model = reader;
        var column = model == newModel ? "embedding_bge" : "embedding_minilm";
        return Query.of("SELECT id, kind, code, name FROM catalog_versioned ORDER BY %s <=> ?::vector LIMIT ?"
                .formatted(column), Vectors.literal(model.embed(text)), k);
    }
}
