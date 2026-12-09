package com.engineeringwithspringboot.kafka.queues;

import java.util.Optional;

/** Episode 8: a crew of workers printing labels from one topic. Close it to stop every worker. */
public interface PrintCrew extends AutoCloseable {

    LabelPrinter printer();

    /** Where records that can never be printed end up, if anywhere. */
    Optional<String> deadLetterTopic();

    @Override
    void close();
}
