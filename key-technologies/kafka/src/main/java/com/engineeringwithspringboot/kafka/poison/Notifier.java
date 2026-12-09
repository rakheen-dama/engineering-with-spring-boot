package com.engineeringwithspringboot.kafka.poison;

import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Episode 7: tells the recipient their parcel is on its way. The mail gateway is a stand-in that records
 * each accepted notification in Postgres (once per scan, so a retried send is harmless).
 */
@Component
public class Notifier {

    private final JdbcClient jdbc;
    private final ObjectProvider<DeliveryHook> hook;

    Notifier(JdbcClient jdbc, ObjectProvider<DeliveryHook> hook) {
        this.jdbc = jdbc;
        this.hook = hook;
    }

    public void notify(String topic, String value) {
        ParcelScan scan;
        try {
            scan = ParcelScan.fromJson(value);
        } catch (RuntimeException e) {
            throw new UnreadableScanException(value, e);
        }
        hook.ifAvailable(h -> h.beforeSend(scan));   // the gateway may be down for a moment
        jdbc.sql("INSERT INTO notification (topic, event_id) VALUES (?, ?) ON CONFLICT DO NOTHING")
                .params(topic, scan.eventId()).update();
    }

    public long sent(String topic) {
        return jdbc.sql("SELECT count(*) FROM notification WHERE topic = ?").param(topic).query(Long.class).single();
    }
}
