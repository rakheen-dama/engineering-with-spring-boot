package com.engineeringwithspringboot.elasticsearch.sync;

import static org.assertj.core.api.Assertions.assertThat;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.engineeringwithspringboot.elasticsearch.ElasticsearchIntegrationTest;
import com.engineeringwithspringboot.elasticsearch.Indices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.math.BigDecimal;
import java.util.Map;
import java.util.concurrent.Executors;

@ElasticsearchIntegrationTest
public abstract class BookStoreContractTest {

    @Autowired Map<String, BookStore> strategies;
    @Autowired ElasticsearchClient client;
    @Autowired Indices indices;
    @Autowired JdbcClient jdbc;
    @Autowired Faults faults;

    protected abstract String strategy();

    BookStore store() {
        return strategies.get(strategy());
    }

    record PgBook(long id, BigDecimal price, long version) {
    }

    @BeforeEach
    void empty() throws Exception {
        jdbc.sql("TRUNCATE book, book_outbox RESTART IDENTITY").update();
        store().createIndex();
    }

    @AfterEach
    void disarm() {
        faults.reset();
    }

    @Test
    void everyChangeReachesTheSearchCopy() throws Exception {
        long dune = store().create("Dune", new BigDecimal("9.99"));
        store().create("Emma", new BigDecimal("7.50"));
        store().reprice(dune, new BigDecimal("11.00"));
        store().reprice(dune, new BigDecimal("12.00"));

        assertSearchCopyMatchesPostgres();
    }

    @Test
    void aCrashBetweenPostgresAndElasticsearchIsRepaired() throws Exception {
        long dune = store().create("Dune", new BigDecimal("9.99"));
        store().sync();

        faults.crashBefore(dune, 2);
        try {
            store().reprice(dune, new BigDecimal("12.00")); // Postgres commits v2 ...
            store().sync();                                  // ... and the process dies before Elasticsearch hears of it
        } catch (Faults.SimulatedCrash expected) {
            // the app restarts
        }

        assertSearchCopyMatchesPostgres();
    }

    @Test
    void anOlderVersionArrivingLateNeverOverwritesANewerOne() throws Exception {
        long dune = store().create("Dune", new BigDecimal("9.99"));
        store().sync();

        var slow = faults.pauseBefore(dune, 2);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> {
                store().reprice(dune, new BigDecimal("20.00")); // v2, held up on its way to Elasticsearch
                store().sync();
                return null;
            });
            slow.awaitReached();

            store().reprice(dune, new BigDecimal("30.00"));     // v3 overtakes it
            store().sync();

            slow.release();                                      // v2 finally arrives
            first.get();
        }

        assertSearchCopyMatchesPostgres();
    }

    private void assertSearchCopyMatchesPostgres() throws Exception {
        store().sync();
        indices.refresh(BookStore.INDEX);

        var rows = jdbc.sql("SELECT id, price, version FROM book ORDER BY id").query(PgBook.class).list();
        for (var row : rows) {
            var doc = client.get(g -> g.index(BookStore.INDEX).id(String.valueOf(row.id())), SyncedBook.class);
            assertThat(doc.found()).as("book %d is in the search copy", row.id()).isTrue();
            assertThat(doc.source().price()).as("price of book %d (Postgres v%d, Elasticsearch _version %d)",
                    row.id(), row.version(), doc.version()).isEqualByComparingTo(row.price());
            assertThat(doc.version()).as("_version of book %d", row.id()).isEqualTo(row.version());
        }
        assertThat(client.count(c -> c.index(BookStore.INDEX)).count()).as("documents vs rows").isEqualTo(rows.size());
    }
}
