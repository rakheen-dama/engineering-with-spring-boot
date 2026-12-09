package com.engineeringwithspringboot.flink.fraud;

import com.engineeringwithspringboot.flink.pipeline.JobContext;
import java.time.Duration;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.co.CoProcessFunction;
import org.apache.flink.streaming.api.windowing.assigners.SlidingEventTimeWindows;
import org.apache.flink.util.Collector;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 9b: the rules stream joined with a plain {@code connect}. A connected stream is
 * partitioned like any other: each rule record goes to <em>one</em> parallel subtask, so only the
 * payments that pass through that subtask see the new threshold. The others keep the old one. (The
 * field is also lost on restart, as in episode 2.)
 */
@Component("rules-connect")
class RulesConnect implements FraudJob {

    @Override
    public void define(StreamExecutionEnvironment env, JobContext ctx) {
        FraudDetection.define(env, ctx, SlidingEventTimeWindows.of(Duration.ofMinutes(30), Duration.ofMinutes(5)),
                (e, c, payments) -> payments.connect(FraudDetection.rules(e, c))
                        .process(new ThresholdInThisSubtask()).name("large payments").uid("large-payments"));
    }

    static class ThresholdInThisSubtask extends CoProcessFunction<Payment, Rule, Payment> {

        private double largePayment = Rule.DEFAULT_LARGE_PAYMENT;

        @Override
        public void processElement1(Payment payment, Context ctx, Collector<Payment> out) {
            if (payment.amount() > largePayment) out.collect(payment);
        }

        @Override
        public void processElement2(Rule rule, Context ctx, Collector<Payment> out) {
            largePayment = rule.largePayment();
        }
    }
}
