package com.engineeringwithspringboot.flink.fraud;

/** Reference data, on its own topic: who owns an account. */
public record Account(String accountId, String owner) {
}
