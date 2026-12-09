package com.engineeringwithspringboot.kafka.groups;

import com.engineeringwithspringboot.kafka.ConsumerLoop;
import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/** Episode 2: a downstream service (notifications, analytics) that records every scan it receives. */
@Component
public class ServiceInbox {

    private final JdbcClient jdbc;
    private final String bootstrapServers;

    ServiceInbox(JdbcClient jdbc, @Value("${spring.kafka.bootstrap-servers}") String bootstrapServers) {
        this.jdbc = jdbc;
        this.bootstrapServers = bootstrapServers;
    }

    /** Starts the service's consumer in the group the layout gives it. */
    public ConsumerLoop subscribe(String service, String topic, GroupLayout layout) {
        return ConsumerLoop.start(bootstrapServers, layout.groupId(service), List.of(topic), Map.of(),
                (consumer, records) -> {
                    for (var record : records) {
                        jdbc.sql("INSERT INTO received_scan (service, topic, event_id) VALUES (?, ?, ?)")
                                .params(service, topic, ParcelScan.fromJson(record.value()).eventId())
                                .update();
                    }
                    consumer.commitSync();
                });
    }

    public long received(String service, String topic) {
        return jdbc.sql("SELECT count(DISTINCT event_id) FROM received_scan WHERE service = ? AND topic = ?")
                .params(service, topic).query(Long.class).single();
    }
}
