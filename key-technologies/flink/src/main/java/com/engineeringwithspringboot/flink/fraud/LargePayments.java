package com.engineeringwithspringboot.flink.fraud;

import com.engineeringwithspringboot.flink.pipeline.JobContext;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;

/** Picks the payments the velocity check counts. Episode 9 fixes the threshold; 9b reads it from a rule. */
@FunctionalInterface
interface LargePayments {

    DataStream<Payment> select(StreamExecutionEnvironment env, JobContext ctx, DataStream<Payment> payments);

    static LargePayments over(double amount) {
        return (env, ctx, payments) -> payments.filter(payment -> payment.amount() > amount).name("large payments");
    }
}
