package com.engineeringwithspringboot.elasticsearch.sync;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.engineeringwithspringboot.elasticsearch.Indices;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.math.BigDecimal;

/**
 * ❌ Commit to Postgres, then index into Elasticsearch. Two writes, no transaction spanning them:
 * a crash between them leaves the search copy stale for good, and two concurrent updates can reach
 * Elasticsearch in the opposite order to the one Postgres committed them in. Last write wins - the older one.
 */
@Component("dual-write")
class DualWrite extends BookStore {

    DualWrite(JdbcClient jdbc, TransactionTemplate tx, ElasticsearchClient client, Indices indices,
              ObjectProvider<IndexingHook> hook) {
        super(jdbc, tx, client, indices, hook);
    }

    @Override
    public long create(String title, BigDecimal price) throws IOException {
        var row = tx.execute(status -> jdbc.sql("""
                        INSERT INTO book (title, price) VALUES (:title, :price) RETURNING id, title, price, version
                        """).param("title", title).param("price", price).query(Row.class).single());
        index(row);
        return row.id();
    }

    @Override
    public void reprice(long bookId, BigDecimal price) throws IOException {
        var row = tx.execute(status -> jdbc.sql("""
                        UPDATE book SET price = :price, version = version + 1 WHERE id = :id
                        RETURNING id, title, price, version
                        """).param("price", price).param("id", bookId).query(Row.class).single());
        index(row);
    }

    private void index(Row row) throws IOException {
        beforeIndex(row.id(), row.version());
        client.index(i -> i.index(INDEX).id(String.valueOf(row.id())).document(row.document()));
    }
}
