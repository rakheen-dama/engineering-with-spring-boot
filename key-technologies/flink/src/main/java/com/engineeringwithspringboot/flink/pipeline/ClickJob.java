package com.engineeringwithspringboot.flink.pipeline;

import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;

/**
 * A Flink job over the clicks topic: it defines a dataflow graph (source, operators, sink) on
 * {@code env}. Each implementation is a Spring bean named by its {@code ?strategy=} key.
 */
public interface ClickJob {

    void define(StreamExecutionEnvironment env, JobContext ctx);
}
