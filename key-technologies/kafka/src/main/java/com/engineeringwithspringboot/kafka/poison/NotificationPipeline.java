package com.engineeringwithspringboot.kafka.poison;

import java.util.Optional;

/**
 * Episode 7: a listener that sends notifications for the scans on its topic. Strategies differ in what
 * happens when sending fails: for a moment (the gateway is down) or for good (a record that is not a scan).
 */
public interface NotificationPipeline {

    String topic();

    String groupId();

    /** Where records go that can never be processed, if anywhere. */
    Optional<String> deadLetterTopic();
}
