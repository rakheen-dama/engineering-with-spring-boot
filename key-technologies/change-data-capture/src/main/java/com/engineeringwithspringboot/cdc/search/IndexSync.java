package com.engineeringwithspringboot.cdc.search;

import java.math.BigDecimal;

/**
 * Episodes 1-3: keep Elasticsearch's copy of the product catalog in step with Postgres.
 * Every strategy writes the product to Postgres; they differ in how the change reaches Elasticsearch.
 */
public interface IndexSync {

    /** This strategy's own Elasticsearch index. */
    String index();

    long create(String name, BigDecimal price);

    void reprice(long id, BigDecimal price);

    void delete(long id);

    /** One round of background catch-up, for strategies that have one (the poller). Tests call it directly. */
    default void sync() {
    }
}
