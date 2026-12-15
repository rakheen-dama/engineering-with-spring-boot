package com.engineeringwithspringboot.webhooks.delivery.pipeline;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 4. The consumer POSTs to every subscriber before it reads the next event. Simple, and fine while every
 * endpoint answers in milliseconds. One endpoint that takes the full timeout holds the whole partition: the
 * events behind it wait, for every other endpoint too.
 */
@Component
@ConditionalOnProperty(name = "delivery.pipeline", havingValue = "inline")
class InlinePipeline implements DeliveryPipeline {

    private static final Logger log = LoggerFactory.getLogger(InlinePipeline.class);

    private final Attempts attempts;

    InlinePipeline(Attempts attempts) {
        this.attempts = attempts;
    }

    @Override
    public boolean claimsAtFanOut() {
        return true;
    }

    @Override
    public void dispatch(List<Claimed> created) {
        for (var delivery : created) {
            try {
                attempts.run(delivery);
            } catch (RuntimeException e) {
                log.warn("attempt of delivery {} not recorded; its lease will bring it back", delivery.id(), e);
            }
        }
    }
}
