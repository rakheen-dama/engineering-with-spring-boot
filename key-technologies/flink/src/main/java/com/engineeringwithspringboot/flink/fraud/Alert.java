package com.engineeringwithspringboot.flink.fraud;

/** A suspected fraud. {@code alertId} is derived from the transactions involved, so a repeat has the same id. */
public record Alert(String alertId, String kind, String accountId, String owner, long eventTime) {
}
