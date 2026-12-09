package com.engineeringwithspringboot.kafka.exactlyonce;

/**
 * Episode 10: a consume-transform-produce step. It reads scans and writes a delivery confirmation for each
 * one to another topic: the input offsets (a write to {@code __consumer_offsets}) and the output records
 * are two writes, and a crash can fall between them.
 */
public interface ConfirmationProcessor {

    /**
     * Starts one instance. {@code instanceId} is stable across restarts of the same instance, like a
     * pod name in a StatefulSet.
     */
    ProcessorInstance start(String input, String output, String group, String instanceId);
}
