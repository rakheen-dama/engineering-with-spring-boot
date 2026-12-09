package com.engineeringwithspringboot.flink.fraud;

import com.engineeringwithspringboot.flink.pipeline.JobContext;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;

/** Episode 9: a fraud detection job. Its topics are named after the context's topic. */
public interface FraudJob {

    void define(StreamExecutionEnvironment env, JobContext ctx);

    static String transactions(JobContext ctx) {
        return ctx.topic() + "-transactions";
    }

    static String accounts(JobContext ctx) {
        return ctx.topic() + "-accounts";
    }

    /** Episode 9b: rule changes for the running job. */
    static String rules(JobContext ctx) {
        return ctx.topic() + "-rules";
    }

    /** Per run: a new job re-reads the input from the start and would repeat an old run's alerts. */
    static String alerts(JobContext ctx) {
        return ctx.runId() + "-alerts";
    }
}
