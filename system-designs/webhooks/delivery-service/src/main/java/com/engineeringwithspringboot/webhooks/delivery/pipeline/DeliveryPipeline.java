package com.engineeringwithspringboot.webhooks.delivery.pipeline;

import java.util.List;

/**
 * Episode 4: who makes the first attempt. {@code delivery.pipeline}: {@code inline} ❌ (the Kafka consumer, before
 * it reads the next event) or {@code staged} (the workers; the consumer only records deliveries). Retries are
 * always the workers'.
 */
public interface DeliveryPipeline {

    /** Whether fan-out records new deliveries already claimed by the consumer (inline). */
    boolean claimsAtFanOut();

    void dispatch(List<Claimed> created);
}
