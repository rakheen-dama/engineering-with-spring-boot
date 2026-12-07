package com.engineeringwithspringboot.scalingwrites.kafka;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.admin.Admin;
import org.springframework.stereotype.Component;

/**
 * The id Kafka gives each topic when it is created. Unlike the name, it changes when a topic is
 * deleted and created again, which is how stored offsets tell which topic they belong to.
 */
@Component
public class TopicIds {

    private final Admin admin;
    private final Map<String, String> known = new ConcurrentHashMap<>();

    public TopicIds(Admin admin) {
        this.admin = admin;
    }

    /** The id last seen for this topic (asks Kafka the first time). */
    public String current(String topic) {
        return known.computeIfAbsent(topic, this::describe);
    }

    /** Asks Kafka again: call when partitions are (re)assigned. */
    public String refresh(String topic) {
        var id = describe(topic);
        known.put(topic, id);
        return id;
    }

    private String describe(String topic) {
        try {
            return admin.describeTopics(List.of(topic)).allTopicNames().get().get(topic).topicId().toString();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Could not describe topic " + topic, e.getCause());
        }
    }
}
