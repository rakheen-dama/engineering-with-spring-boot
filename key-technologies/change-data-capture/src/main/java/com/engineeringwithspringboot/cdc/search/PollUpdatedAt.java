package com.engineeringwithspringboot.cdc.search;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 2. The application writes to Postgres only; a poller asks "which rows have
 * {@code updated_at} after my watermark?" and indexes them. Two blind spots:
 * <ul>
 *   <li>A deleted row has no {@code updated_at} to find, so its document stays searchable.</li>
 *   <li>{@code now()} is when a transaction <em>started</em>, not when it committed. A transaction that
 *       commits after a poll has moved the watermark past its timestamp is never seen at all.</li>
 * </ul>
 * And every poll is a query against the source, changes or not.
 */
@Component("poll-updated-at")
class PollUpdatedAt implements IndexSync {

    record Changed(long id, String name, BigDecimal price, long version, OffsetDateTime updatedAt) {
    }

    private final Catalog catalog;
    private final JdbcClient jdbc;
    private final ElasticsearchClient client;
    private final ObjectProvider<SyncHook> hook;

    PollUpdatedAt(Catalog catalog, JdbcClient jdbc, ElasticsearchClient client, SearchIndex indices,
                  ObjectProvider<SyncHook> hook) {
        this.catalog = catalog;
        this.jdbc = jdbc;
        this.client = client;
        this.hook = hook;
        indices.createIfMissing(index());
    }

    @Override
    public String index() {
        return "products-poll";
    }

    @Override
    public long create(String name, BigDecimal price) {
        return catalog.create(name, price).id();
    }

    @Override
    public void reprice(long id, BigDecimal price) {
        catalog.reprice(id, price);
    }

    @Override
    public void delete(long id) {
        catalog.delete(id);
    }

    @Override
    public synchronized void sync() {
        var watermark = jdbc.sql("SELECT updated_at FROM sync_watermarks WHERE name = 'poll-updated-at'")
                .query(OffsetDateTime.class).optional().orElse(OffsetDateTime.parse("1970-01-01T00:00:00Z"));
        var changed = jdbc.sql("""
                        SELECT id, name, price, version, updated_at FROM products
                        WHERE updated_at > :watermark ORDER BY updated_at LIMIT 1000
                        """)
                .param("watermark", watermark).query(Changed.class).list();
        for (var row : changed) {
            hook.ifAvailable(h -> h.beforeIndex(index(), row.id(), row.version()));
            try {
                client.index(i -> i.index(index()).id(String.valueOf(row.id()))
                        .document(new ProductDoc(row.name(), row.price(), row.version())));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        if (!changed.isEmpty()) {
            jdbc.sql("""
                            INSERT INTO sync_watermarks (name, updated_at) VALUES ('poll-updated-at', :at)
                            ON CONFLICT (name) DO UPDATE SET updated_at = excluded.updated_at
                            """)
                    .param("at", changed.getLast().updatedAt()).update();
        }
    }
}
