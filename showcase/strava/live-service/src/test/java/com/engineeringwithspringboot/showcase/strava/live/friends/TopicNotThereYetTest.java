package com.engineeringwithspringboot.showcase.strava.live.friends;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.live.support.Kafka;
import com.engineeringwithspringboot.showcase.strava.live.support.LiveTest;
import com.engineeringwithspringboot.showcase.strava.live.support.Redis;
import com.engineeringwithspringboot.showcase.strava.live.support.Wire;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * A fresh start: activity-service makes the friendships' topic at its own start, so for a while Kafka answers that there is no
 * such topic. That is no outage. Kafka away is one, said once when it goes and once when it is back.
 */
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
@TestPropertySource(properties = "live.topics.create=false")
class TopicNotThereYetTest extends LiveTest {

    private static final String WENT = "Kafka, for the copy of the friendships, isn't answering";
    private static final String BACK = "Kafka, for the copy of the friendships, is back";

    private static final Redis REDIS = Redis.notStarted();
    private static final Kafka KAFKA = Kafka.notStarted();
    private static Wire wire;

    @DynamicPropertySource
    static void own(DynamicPropertyRegistry registry) {
        REDIS.start();
        KAFKA.start();
        wire = new Wire(REDIS.port());
        registry.add("live.redis.port", wire::port);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::address);
        ownTopic(registry);
    }

    @AfterAll
    static void stop() throws IOException {
        wire.close();
        REDIS.stop();
        KAFKA.stop();
    }

    @Override
    protected Redis redis() {
        return REDIS;
    }

    @Override
    protected Kafka kafka() {
        return KAFKA;
    }

    @Test
    void noTopicYetIsNoOutageButKafkaAwayIs(CapturedOutput output) {
        for (int look = 0; look < 2; look++) {                               // two whole looks that found no topic
            wire.before("'given-up'", () -> { });
            await("a look").atMost(Duration.ofSeconds(20)).until(wire::happened);
        }
        assertThat(warnings(output)).as("Kafka answered: there is no such topic yet").isEmpty();
        assertThat(output.getAll()).doesNotContain(WENT, BACK);

        var ada = somebody("ada");
        var ben = somebody("ben");
        createTopic();
        friends(ada, ben);
        awaitCopied();
        share(ada, update(newActivity(), "RECORDING", 0, 0, 1));
        assertThat(poll(ben, ada, null).status()).isEqualTo(200);
        assertThat(warnings(output)).isEmpty();
        assertThat(output.getAll()).doesNotContain(WENT, BACK);

        KAFKA.stop();
        REDIS.commands().flushall();                                         // a copy is needed while Kafka is away
        await("it is noticed").atMost(Duration.ofSeconds(30)).until(() -> output.getAll().contains(WENT));
        KAFKA.start();                                                       // empty, as a new Kafka is
        createTopic();
        awaitCopied();
        assertThat(output.getAll().split(WENT, -1)).as("one line when it goes").hasSize(2);
        assertThat(output.getAll().split(BACK, -1)).as("one when it is back").hasSize(2);
    }

    /** The service's own; the tests' clients have theirs. */
    private static List<String> warnings(CapturedOutput output) {
        return output.getAll().lines().filter(line -> line.contains(" WARN ") && line.contains("c.e.s.s.live.")).toList();
    }

    private void createTopic() {
        await("the topic is made").atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200)).ignoreExceptions().until(() -> {
            try (var admin = KAFKA.admin()) {
                admin.createTopics(List.of(new NewTopic(topic, 1, (short) 1))).all().get();
            }
            return true;
        });
    }
}
