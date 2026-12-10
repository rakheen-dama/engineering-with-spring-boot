package com.engineeringwithspringboot.cdc.search;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.VersionType;
import com.engineeringwithspringboot.cdc.Change;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * ✅ Episode 3. The application writes to Postgres only. Debezium (in Kafka Connect) reads each committed change
 * from the write-ahead log and publishes it to {@code shop.public.products}; this listener applies it.
 * <ul>
 *   <li>Nothing is missed: deletes and late commits are in the log like everything else, in commit order.</li>
 *   <li>A crash only means the change is delivered again. Each write carries the row's version as an
 *       <em>external</em> version, so Elasticsearch answers 409 to a version it already has (or an older one).</li>
 *   <li>The index is a derived copy: {@link #rebuild()} drops it and asks Debezium to re-read the table.</li>
 * </ul>
 */
@Component("cdc")
class CdcIndexer implements IndexSync {

    static final String GROUP = "search-cdc";

    private final Catalog catalog;
    private final JdbcClient jdbc;
    private final ElasticsearchClient client;
    private final SearchIndex indices;
    private final ObjectProvider<SyncHook> hook;

    CdcIndexer(Catalog catalog, JdbcClient jdbc, ElasticsearchClient client, SearchIndex indices,
               ObjectProvider<SyncHook> hook) {
        this.catalog = catalog;
        this.jdbc = jdbc;
        this.client = client;
        this.indices = indices;
        this.hook = hook;
        indices.createIfMissing(index());
    }

    @Override
    public String index() {
        return "products-cdc";
    }

    @Override
    public long create(String name, BigDecimal price) {
        return catalog.create(name, price).id();      // that's all: the application knows nothing about search
    }

    @Override
    public void reprice(long id, BigDecimal price) {
        catalog.reprice(id, price);
    }

    @Override
    public void delete(long id) {
        catalog.delete(id);
    }

    @KafkaListener(id = GROUP, groupId = GROUP, topics = "shop.public.products")
    void apply(ConsumerRecord<String, String> record) throws IOException {
        if (record.value() == null) return;                              // tombstone after a delete
        var change = Change.parse(record.value());
        var row = change.row();
        var id = row.path("id").asString();
        long version = row.path("version").asLong();
        try {
            if (change.isDelete()) {
                // A delete is one step newer than the last version of the row.
                hook.ifAvailable(h -> h.beforeIndex(index(), Long.parseLong(id), version + 1));
                client.delete(d -> d.index(index()).id(id).versionType(VersionType.External).version(version + 1));
            } else {
                var doc = new ProductDoc(row.path("name").asString(), new BigDecimal(row.path("price").asString()), version);
                hook.ifAvailable(h -> h.beforeIndex(index(), Long.parseLong(id), version));
                client.index(i -> i.index(index()).id(id).document(doc).versionType(VersionType.External).version(version));
            }
        } catch (ElasticsearchException e) {
            if (e.status() != 409) throw e;   // 409: Elasticsearch already has this version or a newer one. Done.
        }
    }

    /**
     * Throws the search copy away and rebuilds it from Postgres while writes go on. The signal row asks Debezium
     * for an incremental snapshot: it re-reads the table in chunks between streamed changes (Netflix's DBLog
     * watermark algorithm), so a re-read row never overwrites a newer streamed change.
     */
    void rebuild() {
        indices.recreate(index());
        jdbc.sql("INSERT INTO debezium_signal (id, type, data) VALUES (:id, 'execute-snapshot', :data)")
                .param("id", "rebuild-" + UUID.randomUUID())
                .param("data", """
                        {"data-collections": ["public.products"], "type": "incremental"}""")
                .update();
    }
}
