package com.engineeringwithspringboot.kafka.retries;

import java.util.Map;

/**
 * Episode 5: the producer retries when an answer does not come back in time. When the request reached
 * the broker and only the reply was lost, the retry sends a record the broker already has.
 */
public interface RetryPolicy {

    Map<String, Object> producerSettings();
}
