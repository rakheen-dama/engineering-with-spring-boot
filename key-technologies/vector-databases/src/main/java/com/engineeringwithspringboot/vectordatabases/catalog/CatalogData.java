package com.engineeringwithspringboot.vectordatabases.catalog;

import com.engineeringwithspringboot.vectordatabases.db.Vectors;
import com.engineeringwithspringboot.vectordatabases.embed.MiniLm;
import java.util.ArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Embeds the catalogue once (about 20 s on a laptop CPU) and stores it in one transaction, so a start that stops
 * halfway leaves nothing behind. Skipped when the whole catalogue is already there; a partial one is replaced.
 */
@Component
@Order(1)
class CatalogData implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CatalogData.class);
    private static final int BATCH = 200;

    private final JdbcClient jdbc;
    private final MiniLm miniLm;
    private final TransactionTemplate tx;

    CatalogData(JdbcClient jdbc, MiniLm miniLm, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.miniLm = miniLm;
        this.tx = tx;
    }

    @Override
    public void run(ApplicationArguments args) {
        var items = Catalog.items();
        if (jdbc.sql("SELECT count(*) FROM catalog").query(Long.class).single() == items.size()) return;
        long started = System.nanoTime();
        var vectors = new ArrayList<float[]>(items.size());
        for (int from = 0; from < items.size(); from += BATCH) {
            var batch = items.subList(from, Math.min(from + BATCH, items.size()));
            vectors.addAll(miniLm.embedAll(batch.stream().map(Catalog.Item::text).toList()));
        }
        tx.executeWithoutResult(status -> {
            jdbc.sql("DELETE FROM catalog").update();
            for (int i = 0; i < items.size(); i++) {
                var item = items.get(i);
                jdbc.sql("INSERT INTO catalog (id, kind, code, name, description, embedding) VALUES (?, ?, ?, ?, ?, ?::vector)")
                        .params(item.id(), item.kind(), item.code(), item.name(), item.description(), Vectors.literal(vectors.get(i)))
                        .update();
            }
        });
        jdbc.sql("ANALYZE catalog").update();
        log.info("Embedded {} catalogue items with {} in {} ms", items.size(), miniLm.model(),
                (System.nanoTime() - started) / 1_000_000);
    }
}
