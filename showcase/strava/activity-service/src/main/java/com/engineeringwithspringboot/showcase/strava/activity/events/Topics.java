package com.engineeringwithspringboot.showcase.strava.activity.events;

import com.engineeringwithspringboot.showcase.strava.activity.ActivityProperties;
import com.engineeringwithspringboot.showcase.strava.activity.shards.Shard;
import com.engineeringwithspringboot.showcase.strava.activity.shards.Shards;
import com.engineeringwithspringboot.showcase.strava.activity.support.DatabaseErrors;
import java.time.Duration;
import java.util.Optional;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Looks after the two topics (contracts/events.md): declares them, in the background, so that a start never waits for Kafka;
 * and tells the topic of friendships everything again if it is another one than the one that was told. Others make their copy of
 * the friendships from it, so it must never have a part of them only.
 */
@Component
class Topics {

    private static final Logger log = LoggerFactory.getLogger(Topics.class);
    private static final Duration ACTIVITIES_KEPT = Duration.ofDays(7);

    private final Shards shards;
    private final KafkaAdmin admin;
    private final KafkaTemplate<String, String> kafka;
    private final Broker broker;
    private final ActivityProperties.Topics topics;
    private long nextLook = System.nanoTime();
    private String lastSeen;

    Topics(Shards shards, KafkaAdmin admin, KafkaTemplate<String, String> kafka, Broker broker, ActivityProperties properties) {
        this.shards = shards;
        this.admin = admin;
        this.kafka = kafka;
        this.broker = broker;
        this.topics = properties.topics();
    }

    /** Every 5 s until everything is as it should be, then every minute. */
    @Scheduled(fixedDelay = 5_000)
    void run() {
        if (broker.log().isAway() || System.nanoTime() - nextLook >= 0) {
            if (look()) {
                nextLook = System.nanoTime() + topics.checkEvery().toNanos();
            }
        }
    }

    /** Whether Kafka and every shard answered. */
    synchronized boolean look() {
        String id;
        try {
            if (topics.create()) {
                admin.createOrModifyTopics(activities(), friendships());
            }
            id = admin.describeTopics(topics.friendships()).get(topics.friendships()).topicId().toString();
            broker.log().answered();
        } catch (RuntimeException e) {
            broker.log().failed(e);
            return false;
        }
        if (lastSeen != null && !lastSeen.equals(id)) {
            // Made anew with all of Kafka, probably, which then gives out producer ids from the start again: ours may be
            // somebody else's there, and what we send be taken for a repetition.
            kafka.getProducerFactory().reset();
        }
        lastSeen = id;
        return shards.all().stream().filter(shard -> !told(shard, id)).toList().isEmpty();
    }

    private NewTopic activities() {
        return TopicBuilder.name(topics.activities()).partitions(topics.partitions()).replicas(topics.replicas())
                .config(TopicConfig.RETENTION_MS_CONFIG, String.valueOf(ACTIVITIES_KEPT.toMillis())).build();
    }

    private NewTopic friendships() {
        return TopicBuilder.name(topics.friendships()).partitions(1).replicas(topics.replicas())
                .config(TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_COMPACT).build();
    }

    private boolean told(Shard shard, String id) {
        try {
            if (toldId(shard).filter(id::equals).isEmpty()) {
                tell(shard, id);
            }
            return true;
        } catch (RuntimeException e) {
            if (!DatabaseErrors.unavailable(e) && !DatabaseErrors.tooSlow(e)) {
                log.error("{} couldn't tell the friendships again; it tries again", shard, e);
            }
            return false;                                 // the others are told; this one the next time
        }
    }

    /**
     * Every row, withdrawn ones too, with the version it has, and which topic now knows them: both or neither. Nobody changes a
     * friendship meanwhile, or the older event could come after the newer, and the topic keeps the last.
     */
    private void tell(Shard shard, String id) {
        var told = shard.inTransaction(() -> {
            shard.db().sql("LOCK TABLE friendships IN SHARE ROW EXCLUSIVE MODE").update();
            if (toldId(shard).filter(id::equals).isPresent()) {
                return 0;                                 // another instance was faster
            }
            shard.db().sql("""
                    INSERT INTO told_topics (topic, topic_id) VALUES (?, ?)
                    ON CONFLICT (topic) DO UPDATE SET topic_id = excluded.topic_id""").params(topics.friendships(), id).update();
            return shard.db().sql("""
                    INSERT INTO outbox (topic, key, payload)
                    SELECT ?, athlete_id || '|' || friend_id, json_build_object('athleteId', athlete_id, 'friendId', friend_id,
                           'accepted', accepted, 'version', version)::text
                    FROM friendships""").param(topics.friendships()).update();
        });
        if (told > 0) {
            log.info("the topic of friendships is a new one: {} tells it all of its {}", shard, told);
        }
    }

    private Optional<String> toldId(Shard shard) {
        return shard.db().sql("SELECT topic_id FROM told_topics WHERE topic = ?").param(topics.friendships())
                .query(String.class).optional();
    }
}
