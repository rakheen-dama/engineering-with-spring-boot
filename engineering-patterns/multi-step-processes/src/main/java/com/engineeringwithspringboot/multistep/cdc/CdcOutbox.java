package com.engineeringwithspringboot.multistep.cdc;

import com.engineeringwithspringboot.multistep.choreography.OrderEvent;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Episode 11's outbox: insert the event, then delete it, inside the caller's
 * transaction. Nothing ever polls this table. The insert is in the WAL; Debezium reads it
 * from there and publishes it.
 */
@Component
public class CdcOutbox {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public CdcOutbox(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void add(OrderEvent event) {
        jdbc.sql("""
                        insert into cdc_outbox (id, aggregatetype, aggregateid, type, payload)
                        values (:id, 'order', :orderId, :type, cast(:payload as jsonb))
                        """)
                .param("id", event.eventId())
                .param("orderId", Long.toString(event.orderId()))
                .param("type", event.type().name())
                .param("payload", json.writeValueAsString(event))
                .update();
        jdbc.sql("delete from cdc_outbox where id = :id").param("id", event.eventId()).update();
    }
}
