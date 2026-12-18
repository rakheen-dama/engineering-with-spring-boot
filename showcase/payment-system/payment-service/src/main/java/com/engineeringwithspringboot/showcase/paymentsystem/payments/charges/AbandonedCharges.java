package com.engineeringwithspringboot.showcase.paymentsystem.payments.charges;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.PaymentsProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.TraceContexts;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Finds attempts whose process died between asking the network and recording the answer. They become {@code unknown},
 * like one that got no answer, and reconciliation-service asks the network about them. A live attempt ends within 11 s,
 * well before {@code payments.abandoned-after}; should one answer later still, its outcome is recorded if the attempt is
 * still open.
 */
@Component
public class AbandonedCharges {

    private static final Logger log = LoggerFactory.getLogger(AbandonedCharges.class);

    private final Transactions transactions;
    private final TraceContexts traces;
    private final PaymentsProperties properties;
    private final MeterRegistry meters;

    AbandonedCharges(Transactions transactions, TraceContexts traces, PaymentsProperties properties, MeterRegistry meters) {
        this.transactions = transactions;
        this.traces = traces;
        this.properties = properties;
        this.meters = meters;
    }

    @Scheduled(fixedDelayString = "${payments.sweep-interval}")
    public void sweep() {
        try {
            for (var found : transactions.abandon(properties.abandonedAfter())) {
                traces.continueTrace(found.traceparent(), "charge abandoned",
                        () -> log.warn("attempt {} found abandoned after {}: its outcome is unknown", found.id(),
                                properties.abandonedAfter()));
                meters.counter("payments.attempts", "outcome", "abandoned").increment();
            }
        } catch (DataAccessException e) {
            log.warn("abandoned charges not looked for this time: {}", e.getMostSpecificCause().getMessage());
        }
    }
}
