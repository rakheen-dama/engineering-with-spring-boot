package com.engineeringwithspringboot.webhooks.delivery.breaker;

import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 6. Every due delivery is attempted, however clearly its endpoint is down: hundreds of pending
 * deliveries each keep their own retry schedule, and the endpoint gets all of them while it is trying to recover.
 */
@Component
@ConditionalOnProperty(name = "delivery.breaker", havingValue = "none")
class NoBreaker implements Breaker {

    @Override
    public void succeeded(UUID endpointId) {
    }

    @Override
    public void failed(UUID endpointId) {
    }
}
