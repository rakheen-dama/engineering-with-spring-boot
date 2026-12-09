package com.engineeringwithspringboot.kafka.queues;

/**
 * Episode 8: start {@code workers} workers that print a label for every record on {@code topic}.
 * Strategies differ in the kind of group the workers join.
 */
public interface LabelWorkers {

    PrintCrew start(String topic, String group, int workers) throws Exception;
}
