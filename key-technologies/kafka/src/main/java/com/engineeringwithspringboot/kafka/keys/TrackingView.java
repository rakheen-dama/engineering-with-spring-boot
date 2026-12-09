package com.engineeringwithspringboot.kafka.keys;

import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Reads {@code parcel-scans} into Postgres: the latest status of each parcel. A scan only wins if it is
 * further along the journey than what is stored, so a scan that arrives late cannot move a parcel back.
 */
@Component
public class TrackingView {

    public record Tracked(String parcelId, String status, int seq) {
    }

    private final JdbcClient jdbc;

    TrackingView(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @KafkaListener(id = "tracking-view", topics = ScanTopic.NAME, groupId = "tracking-view")
    void apply(String json) {
        var scan = ParcelScan.fromJson(json);
        jdbc.sql("""
                INSERT INTO parcel_status (parcel_id, status, seq) VALUES (:parcel, :status, :seq)
                ON CONFLICT (parcel_id) DO UPDATE SET status = EXCLUDED.status, seq = EXCLUDED.seq, updated_at = now()
                WHERE parcel_status.seq < EXCLUDED.seq
                """)
                .param("parcel", scan.parcelId())
                .param("status", scan.status().name())
                .param("seq", scan.seq())
                .update();
    }

    public Optional<Tracked> find(String parcelId) {
        return jdbc.sql("SELECT parcel_id, status, seq FROM parcel_status WHERE parcel_id = ?")
                .param(parcelId).query(Tracked.class).optional();
    }
}
