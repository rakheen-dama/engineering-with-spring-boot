package com.engineeringwithspringboot.vectordatabases.catalog;

import com.engineeringwithspringboot.vectordatabases.db.Vectors;
import com.engineeringwithspringboot.vectordatabases.embed.MiniLm;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Embeds the catalogue once (a few seconds on a laptop CPU) and stores it; skipped when it is already there. */
@Component
@Order(1)
class CatalogData implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CatalogData.class);
    private static final int BATCH = 200;

    private final JdbcClient jdbc;
    private final MiniLm miniLm;

    CatalogData(JdbcClient jdbc, MiniLm miniLm) {
        this.jdbc = jdbc;
        this.miniLm = miniLm;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (jdbc.sql("SELECT count(*) FROM catalog").query(Long.class).single() > 0) return;
        var items = Catalog.items();
        long started = System.nanoTime();
        for (int from = 0; from < items.size(); from += BATCH) {
            var batch = items.subList(from, Math.min(from + BATCH, items.size()));
            var vectors = miniLm.embedAll(batch.stream().map(Catalog.Item::text).toList());
            for (int i = 0; i < batch.size(); i++) {
                var item = batch.get(i);
                jdbc.sql("INSERT INTO catalog (id, kind, code, name, description, embedding) VALUES (?, ?, ?, ?, ?, ?::vector)")
                        .params(item.id(), item.kind(), item.code(), item.name(), item.description(), Vectors.literal(vectors.get(i)))
                        .update();
            }
        }
        jdbc.sql("ANALYZE catalog").update();
        log.info("Embedded {} catalogue items with {} in {} ms", items.size(), miniLm.model(),
                (System.nanoTime() - started) / 1_000_000);
    }
}
