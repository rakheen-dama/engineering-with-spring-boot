package com.engineeringwithspringboot.showcase.strava.live.friends;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.live.support.LiveTest;
import com.engineeringwithspringboot.showcase.strava.live.support.Redis;
import com.engineeringwithspringboot.showcase.strava.live.support.Wire;
import java.io.IOException;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * The topic is deleted, made again and filled past the old position while the listener stands still, for less than its session's
 * timeout: Kafka's client then goes on at the old position. Here it stands still because Redis doesn't answer it.
 */
@DirtiesContext
@TestPropertySource(properties = "live.redis.timeout=20s")
class TopicRemadeTest extends LiveTest {

    private static final Redis REDIS = Redis.notStarted();
    private static Wire wire;

    @DynamicPropertySource
    static void own(DynamicPropertyRegistry registry) {
        REDIS.start();
        wire = new Wire(REDIS.port());
        registry.add("live.redis.port", wire::port);
        ownTopic(registry);
    }

    @AfterAll
    static void stop() throws IOException {
        wire.close();
        REDIS.stop();
    }

    @Autowired
    private FriendshipListener listener;

    @Override
    protected Redis redis() {
        return REDIS;
    }

    @Test
    void whoWasTurnedAwayInTheNewTopicIsTurnedAway() {
        var ada = somebody("ada");
        var ben = somebody("ben");
        awaitCopied();
        friends(ada, ben);
        fill(20);
        awaitApplied();
        share(ada, update(newActivity(), "RECORDING", 0, 0, 1));
        assertThat(poll(ben, ada, null).status()).isEqualTo(200);

        wire.before("who was turned away since", wire::hold);                 // the script that keeps a friendship
        says(somebody("x"), somebody("y"), true);
        await("the listener stands still").atMost(Duration.ofSeconds(20)).until(wire::happened);
        try {
            kafka().remake(topic);
            says(ada, ben, false);
            fill(60);
        } finally {
            wire.deliver();
        }
        await("Ben is turned away").atMost(Duration.ofSeconds(20)).until(() -> poll(ben, ada, null).status() == 404);
        assertThat(REDIS.commands().exists("live:friends-copied")).as("by the listener: Redis lost nothing").isEqualTo(1);
    }

    /** What was read is taken out of Redis behind the listener's back: if it read it again, it would be there again. */
    @Test
    void theSameTopicIsNotReadAgain() {
        var ada = somebody("ada");
        awaitCopied();
        says(ada, somebody("ben"), true);
        awaitApplied();
        listener.look();                                                        // it knows the topic now
        says(somebody("x"), somebody("y"), true);
        awaitApplied();
        assertThat(REDIS.commands().del("live:friends:" + ada)).isEqualTo(1);
        for (int i = 0; i < 3; i++) {
            listener.look();
            says(somebody("x"), somebody("y"), true);                           // behind whatever it went back to
            awaitApplied();
        }
        assertThat(REDIS.commands().exists("live:friends:" + ada)).isZero();
    }

    private void fill(int events) {
        for (int i = 0; i < events; i++) {
            says(somebody("x"), somebody("y"), true);
        }
    }
}
