package com.engineeringwithspringboot.webhooks.delivery.pipeline;

import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * ✅ Episode 4. The consumer only records deliveries and moves on; the workers attempt them, at most
 * {@code concurrency-per-endpoint} at a time per endpoint. A slow endpoint ties up that many workers and no more,
 * and the events behind it keep flowing to everyone else.
 */
@Component
@ConditionalOnProperty(name = "delivery.pipeline", havingValue = "staged", matchIfMissing = true)
class StagedPipeline implements DeliveryPipeline {

    private final Workers workers;

    StagedPipeline(Workers workers) {
        this.workers = workers;
    }

    @Override
    public boolean claimsAtFanOut() {
        return false;
    }

    @Override
    public void dispatch(List<Claimed> created) {
        if (!created.isEmpty()) {
            workers.wake();
        }
    }
}
