package com.engineeringwithspringboot.temporal.holds;

import io.temporal.activity.Activity;
import java.time.Duration;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class HoldActivitiesImpl implements HoldActivities {

    private final JdbcClient jdbc;

    HoldActivitiesImpl(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void reserve(String holdId) {
        jdbc.sql("INSERT INTO holds (hold_id, status) VALUES (?, 'HELD') ON CONFLICT DO NOTHING").param(holdId).update();
    }

    @Override
    public void confirm(String holdId) {
        close(holdId, "PAID");
    }

    @Override
    public void release(String holdId) {
        close(holdId, "RELEASED");
    }

    @Override
    public boolean waitForPayment(String holdId, Duration holdFor) {
        var deadline = Instant.now().plus(holdFor);
        while (Instant.now().isBefore(deadline)) {
            // Tells Temporal this attempt is alive, and throws once its workflow is gone (cancelled or terminated).
            Activity.getExecutionContext().heartbeat(null);
            if (jdbc.sql("SELECT paid FROM holds WHERE hold_id = ?").param(holdId).query(Boolean.class).single()) return true;
            try {
                Thread.sleep(200); // a worker thread, and an activity slot, spent doing nothing
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    private void close(String holdId, String status) {
        jdbc.sql("UPDATE holds SET status = ?, closed_at = now() WHERE hold_id = ? AND status = 'HELD'").params(status, holdId).update();
    }
}
