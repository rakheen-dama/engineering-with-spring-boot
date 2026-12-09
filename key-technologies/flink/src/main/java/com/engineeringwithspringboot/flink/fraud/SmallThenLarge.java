package com.engineeringwithspringboot.flink.fraud;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.apache.flink.cep.functions.PatternProcessFunction;
import org.apache.flink.cep.pattern.Pattern;
import org.apache.flink.cep.pattern.conditions.SimpleCondition;
import org.apache.flink.util.Collector;

/**
 * A card tested with a tiny payment, then immediately used for a large one, within 5 minutes. A
 * sequence across events is what CEP (complex event processing) is for: Flink keeps a small state
 * machine per card instead of hand-written state and timers.
 */
final class SmallThenLarge {

    static final Pattern<Payment, ?> PATTERN = Pattern.<Payment>begin("small")
            .where(SimpleCondition.of(payment -> payment.amount() < 10))
            .next("large")
            .where(SimpleCondition.of(payment -> payment.amount() > 1000))
            .within(Duration.ofMinutes(5));

    private SmallThenLarge() {
    }

    static class ToAlert extends PatternProcessFunction<Payment, Alert> {

        @Override
        public void processMatch(Map<String, List<Payment>> match, Context ctx, Collector<Alert> out) {
            var small = match.get("small").getFirst();
            var large = match.get("large").getFirst();
            out.collect(new Alert("pattern:" + small.txId() + ":" + large.txId(), "small-then-large",
                    large.accountId(), large.owner(), large.eventTime()));
        }
    }
}
