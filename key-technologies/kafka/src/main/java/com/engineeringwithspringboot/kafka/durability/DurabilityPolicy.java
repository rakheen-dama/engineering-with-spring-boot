package com.engineeringwithspringboot.kafka.durability;

import java.util.Map;

/**
 * Episode 4: when may the producer tell the caller "stored"? The topic is the same for every strategy:
 * three replicas, {@code min.insync.replicas=2}. Only the producer's {@code acks} differs.
 */
public interface DurabilityPolicy {

    Map<String, Object> producerSettings();
}
