package com.engineeringwithspringboot.elasticsearch.sync;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.VersionType;
import com.engineeringwithspringboot.elasticsearch.Indices;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;

/**
 * ✅ Write the change and an outbox row in one Postgres transaction; a relay copies outbox rows to
 * Elasticsearch, at least once, in any order. Order doesn't matter because each copy carries the row's
 * version as an <em>external</em> {@code _version}: Elasticsearch keeps a document only if its version is
 * higher than the one it has, and answers 409 to anything older or repeated.
 * (multi-step-processes did the same hand-off with an outbox and with Debezium reading the WAL.)
 */
@Component("outbox-external")
class OutboxExternalVersion extends BookStore {

    OutboxExternalVersion(JdbcClient jdbc, TransactionTemplate tx, ElasticsearchClient client, Indices indices,
                          ObjectProvider<IndexingHook> hook) {
        super(jdbc, tx, client, indices, hook);
    }

    @Override
    public long create(String title, BigDecimal price) {
        return tx.execute(status -> {
            var row = jdbc.sql("INSERT INTO book (title, price) VALUES (:title, :price) RETURNING id, title, price, version")
                    .param("title", title).param("price", price).query(Row.class).single();
            enqueue(row);
            return row.id();
        });
    }

    @Override
    public void reprice(long bookId, BigDecimal price) {
        tx.executeWithoutResult(status -> enqueue(jdbc.sql("""
                        UPDATE book SET price = :price, version = version + 1 WHERE id = :id
                        RETURNING id, title, price, version
                        """).param("price", price).param("id", bookId).query(Row.class).single()));
    }

    private void enqueue(Row row) {
        jdbc.sql("INSERT INTO book_outbox (book_id, version, title, price) VALUES (:id, :version, :title, :price)")
                .param("id", row.id()).param("version", row.version())
                .param("title", row.title()).param("price", row.price()).update();
    }

    /** The relay: claim a batch (other relays skip it), copy it, delete it - all in one transaction. */
    @Override
    public void sync() {
        boolean more = true;
        while (more) {
            more = Boolean.TRUE.equals(tx.execute(status -> {
                var batch = jdbc.sql("""
                                SELECT id AS outbox_id, book_id, title, price, version FROM book_outbox
                                ORDER BY id LIMIT 100 FOR UPDATE SKIP LOCKED
                                """).query(Pending.class).list();
                for (var pending : batch) {
                    indexIfNewer(pending.row());
                    jdbc.sql("DELETE FROM book_outbox WHERE id = :id").param("id", pending.outboxId()).update();
                }
                return !batch.isEmpty();
            }));
        }
    }

    private record Pending(long outboxId, long bookId, String title, BigDecimal price, long version) {
        Row row() {
            return new Row(bookId, title, price, version);
        }
    }

    private void indexIfNewer(Row row) {
        beforeIndex(row.id(), row.version());
        try {
            client.index(i -> i.index(INDEX).id(String.valueOf(row.id())).document(row.document())
                    .versionType(VersionType.External)
                    .version(row.version()));
        } catch (ElasticsearchException e) {
            if (e.status() != 409) throw e; // Elasticsearch already has this version or a newer one: done
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
