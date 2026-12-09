package com.engineeringwithspringboot.flink.fraud;

import com.engineeringwithspringboot.flink.pipeline.JobContext;
import java.time.Duration;
import org.apache.flink.api.common.state.MapStateDescriptor;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.co.BroadcastProcessFunction;
import org.apache.flink.streaming.api.windowing.assigners.SlidingEventTimeWindows;
import org.apache.flink.util.Collector;
import org.springframework.stereotype.Component;

/**
 * ✅ Episode 9b: {@code broadcast()} sends every rule record to every parallel subtask, and each keeps
 * it in broadcast state: the same map on all subtasks, written only from the broadcast side, and
 * included in checkpoints. Every payment is judged against the latest rule, wherever it is processed,
 * and the job never restarts to change a threshold.
 */
@Component("rules-broadcast")
class RulesBroadcast implements FraudJob {

    static final MapStateDescriptor<String, Rule> RULES = new MapStateDescriptor<>("rules", String.class, Rule.class);

    @Override
    public void define(StreamExecutionEnvironment env, JobContext ctx) {
        FraudDetection.define(env, ctx, SlidingEventTimeWindows.of(Duration.ofMinutes(30), Duration.ofMinutes(5)),
                (e, c, payments) -> payments.connect(FraudDetection.rules(e, c).broadcast(RULES))
                        .process(new ThresholdFromBroadcastState()).name("large payments").uid("large-payments"));
    }

    static class ThresholdFromBroadcastState extends BroadcastProcessFunction<Payment, Rule, Payment> {

        @Override
        public void processElement(Payment payment, ReadOnlyContext ctx, Collector<Payment> out) throws Exception {
            var rule = ctx.getBroadcastState(RULES).get("large-payment");
            double largePayment = rule == null ? Rule.DEFAULT_LARGE_PAYMENT : rule.largePayment();
            if (payment.amount() > largePayment) out.collect(payment);
        }

        @Override
        public void processBroadcastElement(Rule rule, Context ctx, Collector<Payment> out) throws Exception {
            ctx.getBroadcastState(RULES).put("large-payment", rule);
        }
    }
}
