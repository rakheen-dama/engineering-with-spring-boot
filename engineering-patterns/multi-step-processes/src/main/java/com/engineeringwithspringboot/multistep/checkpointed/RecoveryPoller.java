package com.engineeringwithspringboot.multistep.checkpointed;

import com.engineeringwithspringboot.multistep.order.FulfillmentStrategy;
import com.engineeringwithspringboot.multistep.order.OrderStore;
import com.engineeringwithspringboot.multistep.order.Recoverable;
import java.util.Map;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The part the database can't do by itself: notice an order whose driver died
 * (its lease ran out), claim it so no other instance does, and carry on.
 * Every instance runs this; {@code FOR UPDATE SKIP LOCKED} splits the work.
 */
@Component
public class RecoveryPoller {

    private static final Logger log = LoggerFactory.getLogger(RecoveryPoller.class);

    private final Map<String, FulfillmentStrategy> strategies;
    private final OrderStore store;

    public RecoveryPoller(Map<String, FulfillmentStrategy> strategies, OrderStore store) {
        this.strategies = strategies;
        this.store = store;
    }

    @Scheduled(fixedDelayString = "${multistep.recovery-interval}")
    public void recoverStalledOrders() {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            strategies.forEach((key, strategy) -> {
                if (strategy instanceof Recoverable recoverable) {
                    for (long orderId : store.claimStalled(key, 50)) {
                        executor.submit(() -> resume(recoverable, orderId));
                    }
                }
            });
        }
    }

    private static void resume(Recoverable strategy, long orderId) {
        try {
            strategy.resume(orderId);
        } catch (RuntimeException e) {
            log.info("Resuming order {} failed, will retry when its lease runs out: {}", orderId, e.toString());
        }
    }
}
