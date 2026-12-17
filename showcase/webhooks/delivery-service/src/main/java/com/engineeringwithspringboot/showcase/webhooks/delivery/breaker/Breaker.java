package com.engineeringwithspringboot.showcase.webhooks.delivery.breaker;

import com.engineeringwithspringboot.showcase.webhooks.delivery.DeliveryProperties;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * A circuit per endpoint (lesson episode 6). After {@code breaker-threshold} consecutive failures it opens: no
 * attempts for {@code breaker-cooldown}, then one probe. A failed probe opens it again; a success closes it.
 * Deliveries wait while it is open: they are not dropped and spend no attempts. The state lives in
 * {@code endpoint_health}, shared by every instance; the workers' claim skips open circuits. Runs inside the
 * transaction that records the attempt.
 */
@Component
public class Breaker {

    private static final Logger log = LoggerFactory.getLogger(Breaker.class);

    private final JdbcClient jdbc;
    private final DeliveryProperties properties;

    public Breaker(JdbcClient jdbc, DeliveryProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    public void succeeded(UUID endpointId) {
        var wasOpen = jdbc.sql("""
                UPDATE endpoint_health SET consecutive_failures = 0, open_until = NULL
                WHERE endpoint_id = :id AND open_until IS NOT NULL RETURNING endpoint_id""")
                .param("id", endpointId).query(UUID.class).optional().isPresent();
        if (wasOpen) {
            log.info("endpoint {}: the probe succeeded; circuit closed", endpointId);
        } else {
            jdbc.sql("""
                    UPDATE endpoint_health SET consecutive_failures = 0
                    WHERE endpoint_id = :id AND consecutive_failures > 0""").param("id", endpointId).update();
        }
    }

    public void failed(UUID endpointId) {
        jdbc.sql("""
                INSERT INTO endpoint_health AS h (endpoint_id, consecutive_failures, open_until)
                VALUES (:id, 1, CASE WHEN 1 >= :threshold THEN now() + make_interval(secs => :cooldown) END)
                ON CONFLICT (endpoint_id) DO UPDATE SET
                    consecutive_failures = h.consecutive_failures + 1,
                    open_until = CASE WHEN h.consecutive_failures + 1 >= :threshold
                                      THEN now() + make_interval(secs => :cooldown) ELSE h.open_until END""")
                .param("id", endpointId).param("threshold", properties.breakerThreshold())
                .param("cooldown", properties.breakerCooldown().toMillis() / 1000.0)
                .update();
        var state = jdbc.sql("SELECT consecutive_failures, open_until FROM endpoint_health WHERE endpoint_id = :id")
                .param("id", endpointId)
                .query((rs, n) -> new Object[] {rs.getInt(1), rs.getTimestamp(2)}).single();
        int failures = (Integer) state[0];
        if (failures == properties.breakerThreshold()) {
            log.warn("endpoint {}: {} consecutive failures; circuit open until {} (then one probe)", endpointId,
                    failures, ((java.sql.Timestamp) state[1]).toInstant());
        } else if (failures > properties.breakerThreshold()) {
            log.info("endpoint {}: the probe failed ({} in a row); circuit open again until {}", endpointId, failures,
                    ((java.sql.Timestamp) state[1]).toInstant());
        }
    }
}
