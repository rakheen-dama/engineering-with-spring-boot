package com.engineeringwithspringboot.vectordatabases.models;

import com.engineeringwithspringboot.vectordatabases.catalog.Catalog;
import com.engineeringwithspringboot.vectordatabases.embed.BgeSmall;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The re-embedding job's output: every catalogue item embedded with the new model, in id order. Computed once per JVM
 * (about half a minute) and kept, so each test or demo that replays the migration doesn't pay for it again.
 */
@Component
public class Backfill {

    private static final Logger log = LoggerFactory.getLogger(Backfill.class);

    private final BgeSmall bge;
    private List<float[]> vectors;

    public Backfill(BgeSmall bge) {
        this.bge = bge;
    }

    /** The new model's vector for each item; index i is item id i + 1. */
    public synchronized List<float[]> vectors() {
        if (vectors == null) {
            long started = System.nanoTime();
            vectors = bge.embedAll(Catalog.items().stream().map(Catalog.Item::text).toList());
            log.info("Embedded {} catalogue items with {} in {} ms", vectors.size(), bge.model(),
                    (System.nanoTime() - started) / 1_000_000);
        }
        return vectors;
    }
}
