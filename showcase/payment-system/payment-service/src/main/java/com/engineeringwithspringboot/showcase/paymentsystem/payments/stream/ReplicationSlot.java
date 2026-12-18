package com.engineeringwithspringboot.showcase.paymentsystem.payments.stream;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.PaymentsProperties;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The change stream as the database sees it: the slot that keeps WAL for it, and whether it ever got going. */
@Repository
class ReplicationSlot {

    /** @param waitingBytes WAL written since the last position the stream confirmed */
    record State(boolean active, long waitingBytes) {
    }

    private final JdbcClient jdbc;
    private final String slot;

    ReplicationSlot(JdbcClient jdbc, PaymentsProperties properties) {
        this.jdbc = jdbc;
        this.slot = properties.changeStream().slot();
    }

    Optional<State> now() {
        return jdbc.sql("""
                SELECT active, pg_wal_lsn_diff(pg_current_wal_lsn(), coalesce(confirmed_flush_lsn, restart_lsn))::bigint
                               AS waiting_bytes
                FROM pg_replication_slots
                WHERE slot_name = :slot AND coalesce(confirmed_flush_lsn, restart_lsn) IS NOT NULL""")
                .param("slot", slot).query(State.class).optional();
    }

    boolean startedBefore() {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM change_stream_starts WHERE slot = :slot)").param("slot", slot)
                .query(Boolean.class).single();
    }

    void started() {
        jdbc.sql("INSERT INTO change_stream_starts (slot, position_saved_at) VALUES (:slot, now()) ON CONFLICT DO NOTHING")
                .param("slot", slot).update();
    }
}
