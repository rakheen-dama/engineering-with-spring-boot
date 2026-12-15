package com.engineeringwithspringboot.webhooks.delivery.breaker;

import com.engineeringwithspringboot.webhooks.delivery.DeliveryProperties;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * ✅ Episode 6. A circuit per endpoint. After {@code breaker-threshold} consecutive failures it opens: no attempts
 * for {@code breaker-cooldown}, then one probe. A failed probe opens it again; a success closes it. Deliveries
 * wait while it is open, they are not dropped and spend no attempts.
 */
@Component
@ConditionalOnProperty(name = "delivery.breaker", havingValue = "per-endpoint", matchIfMissing = true)
class EndpointBreaker implements Breaker {

    private final JdbcClient jdbc;
    private final DeliveryProperties properties;

    EndpointBreaker(JdbcClient jdbc, DeliveryProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    @Override
    public void succeeded(UUID endpointId) {
        jdbc.sql("UPDATE endpoint_health SET consecutive_failures = 0, open_until = NULL WHERE endpoint_id = :id")
                .param("id", endpointId).update();
    }

    @Override
    public void failed(UUID endpointId) {
        jdbc.sql("""
                INSERT INTO endpoint_health AS h (endpoint_id, consecutive_failures) VALUES (:id, 1)
                ON CONFLICT (endpoint_id) DO UPDATE SET
                    consecutive_failures = h.consecutive_failures + 1,
                    open_until = CASE WHEN h.consecutive_failures + 1 >= :threshold
                                      THEN now() + make_interval(secs => :cooldown) ELSE h.open_until END""")
                .param("id", endpointId).param("threshold", properties.breakerThreshold())
                .param("cooldown", properties.breakerCooldown().toMillis() / 1000.0)
                .update();
    }
}
