package com.engineeringwithspringboot.cdc.search;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 1. The application writes to both stores: commit to Postgres, then index into Elasticsearch.
 * No transaction spans the two, so a crash (or a failed request) after the commit leaves the search copy
 * stale until something happens to write that product again. Often nothing does.
 */
@Component("dual-write")
class DualWrite implements IndexSync {

    private final Catalog catalog;
    private final ElasticsearchClient client;
    private final ObjectProvider<SyncHook> hook;

    DualWrite(Catalog catalog, ElasticsearchClient client, SearchIndex indices, ObjectProvider<SyncHook> hook) {
        this.catalog = catalog;
        this.client = client;
        this.hook = hook;
        indices.createIfMissing(index());
    }

    @Override
    public String index() {
        return "products-dual-write";
    }

    @Override
    public long create(String name, BigDecimal price) {
        var row = catalog.create(name, price);   // write 1: committed
        index(row);                              // write 2: may never happen
        return row.id();
    }

    @Override
    public void reprice(long id, BigDecimal price) {
        index(catalog.reprice(id, price));
    }

    @Override
    public void delete(long id) {
        var row = catalog.delete(id);
        hook.ifAvailable(h -> h.beforeIndex(index(), id, row.version() + 1));
        try {
            client.delete(d -> d.index(index()).id(String.valueOf(id)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void index(Catalog.Row row) {
        hook.ifAvailable(h -> h.beforeIndex(index(), row.id(), row.version()));
        try {
            client.index(i -> i.index(index()).id(String.valueOf(row.id())).document(row.doc()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
