package com.engineeringwithspringboot.flink.fraud;

/** A card payment. {@code eventTime}: when the card was used (epoch millis). */
public record Transaction(String txId, String accountId, String cardId, double amount, long eventTime) {
}
