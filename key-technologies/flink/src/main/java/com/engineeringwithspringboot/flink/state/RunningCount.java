package com.engineeringwithspringboot.flink.state;

/** A user's click total so far. */
public record RunningCount(String key, long clicks) {
}
