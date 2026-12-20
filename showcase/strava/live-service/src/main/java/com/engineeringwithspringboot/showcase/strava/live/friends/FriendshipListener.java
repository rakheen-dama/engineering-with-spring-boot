package com.engineeringwithspringboot.showcase.strava.live.friends;

import com.engineeringwithspringboot.showcase.strava.live.LiveProperties;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.Uuid;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.listener.AbstractConsumerSeekAware;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keeps the copy up to date. The position in the topic is committed once Redis has the event.
 *
 * <p>If the topic is made anew, the old position says nothing about it, and Kafka's client may go on there: whoever was turned
 * away in what it passes over could go on looking. So the topic's id is compared, and the listener goes back to the beginning
 * when it is another one. It also begins there whenever it is assigned: the topic is small, and which one a committed position
 * belongs to isn't known. The versions make reading again harmless.
 */
@Component
class FriendshipListener extends AbstractConsumerSeekAware {

    private final Friendships friendships;
    private final JsonMapper json;
    private final KafkaAdmin kafka;
    private final String topic;
    private Uuid reading;

    FriendshipListener(Friendships friendships, JsonMapper json, KafkaAdmin kafka, LiveProperties properties) {
        this.friendships = friendships;
        this.json = json;
        this.kafka = kafka;
        this.topic = properties.topics().friendships();
    }

    @KafkaListener(topics = "${live.topics.friendships}")
    void on(ConsumerRecord<String, String> event) {
        friendships.keep(List.of(Friendship.read(json, event.value())));
    }

    @Override
    public void onPartitionsAssigned(Map<TopicPartition, Long> positions, ConsumerSeekCallback callback) {
        super.onPartitionsAssigned(positions, callback);
        callback.seekToBeginning(positions.keySet());
    }

    @Scheduled(fixedDelay = 5_000)
    void look() {
        Uuid id;
        try {
            id = kafka.describeTopics(topic).get(topic).topicId();
        } catch (RuntimeException e) {
            return;                                          // Kafka is away, or the topic isn't there yet: soon again
        }
        if (!id.equals(reading)) {
            seekToBeginning();
            reading = id;
        }
    }
}
