package com.engineeringwithspringboot.elasticsearch.sync;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.engineeringwithspringboot.elasticsearch.Indices;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.math.BigDecimal;

/** Episode 9: books live in Postgres; search runs on a copy in Elasticsearch that must not drift. */
public abstract class BookStore {

    public static final String INDEX = "synced-books";

    protected final JdbcClient jdbc;
    protected final TransactionTemplate tx;
    protected final ElasticsearchClient client;
    private final Indices indices;
    private final ObjectProvider<IndexingHook> hook;

    protected BookStore(JdbcClient jdbc, TransactionTemplate tx, ElasticsearchClient client, Indices indices,
                        ObjectProvider<IndexingHook> hook) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.client = client;
        this.indices = indices;
        this.hook = hook;
    }

    public void createIndex() throws IOException {
        indices.recreate(INDEX, """
                {
                  "settings": { "number_of_shards": 1, "number_of_replicas": 0 },
                  "mappings": { "properties": {
                    "id": { "type": "long" }, "title": { "type": "text" }, "price": { "type": "scaled_float", "scaling_factor": 100 }
                  } }
                }
                """);
    }

    /** @return the new book's id */
    public abstract long create(String title, BigDecimal price) throws IOException;

    public abstract void reprice(long bookId, BigDecimal price) throws IOException;

    /** Copy pending changes to Elasticsearch. Nothing to do when writes go there directly. */
    public void sync() throws IOException {
    }

    protected void beforeIndex(long bookId, long version) {
        hook.ifAvailable(h -> h.beforeIndex(bookId, version));
    }

    protected record Row(long id, String title, BigDecimal price, long version) {
        SyncedBook document() {
            return new SyncedBook(id, title, price);
        }
    }
}
