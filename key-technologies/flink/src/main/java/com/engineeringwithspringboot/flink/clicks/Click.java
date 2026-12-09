package com.engineeringwithspringboot.flink.clicks;

/**
 * One ad click. {@code eventTime} (epoch millis) is when the user clicked, which can be long before
 * the click reaches Kafka or Flink.
 */
public record Click(String clickId, String userId, String adId, long eventTime) {
}
