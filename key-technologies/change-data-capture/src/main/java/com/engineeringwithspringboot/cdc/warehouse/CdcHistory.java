package com.engineeringwithspringboot.cdc.warehouse;

import com.engineeringwithspringboot.cdc.Change;
import com.engineeringwithspringboot.cdc.Target;
import java.math.BigDecimal;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * ✅ The same change topic the search index reads (episode 3), consumed by a second, independent consumer group.
 * Every committed version arrives, in order, including deletes, and nothing reads the products table to find
 * them: Debezium reads the WAL Postgres writes anyway. Adding this consumer changed no application code.
 */
@Component("cdc-history")
class CdcHistory implements WarehouseLoad {

    static final String GROUP = "warehouse-cdc";

    private final JdbcClient warehouse;

    CdcHistory(Target target) {
        this.warehouse = target.warehouse();
    }

    @Override
    public String name() {
        return "cdc-history";
    }

    @KafkaListener(id = GROUP, groupId = GROUP, topics = "shop.public.products")
    void apply(ConsumerRecord<String, String> record) {
        if (record.value() == null) return;
        var change = Change.parse(record.value());
        var row = change.row();
        // The primary key makes a redelivered (or re-snapshotted) version a no-op.
        warehouse.sql("""
                        INSERT INTO product_history (loaded_by, product_id, version, deleted, name, price)
                        VALUES ('cdc-history', :id, :version, :deleted, :name, :price) ON CONFLICT DO NOTHING
                        """)
                .param("id", row.path("id").asLong()).param("version", row.path("version").asLong())
                .param("deleted", change.isDelete()).param("name", row.path("name").asString())
                .param("price", new BigDecimal(row.path("price").asString())).update();
    }
}
