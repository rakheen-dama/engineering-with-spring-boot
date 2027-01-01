package com.engineeringwithspringboot.showcase.topk.loaningest.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.loaningest.support.App;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Kafka;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Together;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.ConfigResource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** contracts/events.md, "Declaring", with a Kafka that answers. {@link KafkaAwayTest} has one that doesn't. */
class TopicTest {

    private final String topic = "loans." + UUID.randomUUID();
    private final Admin admin = Kafka.shared().admin();

    @AfterEach
    void close() {
        admin.close();
    }

    @Test
    void madeWithTheContractsSettings() throws Exception {
        try (var app = app()) {
            app.awaitReady();
            assertThat(partitions()).isEqualTo(4);
            assertThat(retention()).isEqualTo("1209600000");
            assertThat(app.handIn("desk-01", "k", App.titles(1)).status()).isEqualTo(202);
        }
    }

    /** loan-counter came first, or somebody has chosen other settings. */
    @Test
    void oneThatIsThereIsLeftAlone() throws Exception {
        make(new NewTopic(topic, 2, (short) 1).configs(Map.of("retention.ms", "3600000")));
        try (var app = app()) {
            app.awaitReady();
            assertThat(partitions()).isEqualTo(2);
            assertThat(retention()).isEqualTo("3600000");
        }
    }

    /** Where topics are managed elsewhere, it waits for them and makes none. */
    @Test
    void managedElsewhere() throws Exception {
        try (var app = app("INGEST_CREATE_TOPICS=false")) {
            await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(4)).until(() -> !app.ready());
            assertThat(admin.listTopics().names().get(10, TimeUnit.SECONDS)).doesNotContain(topic);
            assertThat(app.handIn("desk-01", "k", App.titles(1)).code()).isEqualTo("not-recorded");
            make(new NewTopic(topic, 4, (short) 1));
            app.awaitReady();
            assertThat(app.handIn("desk-01", "k", App.titles(1)).status()).isEqualTo(202);
        }
    }

    /** A burst onto a topic that has just been made must not leave a producer stuck. */
    @Test
    void ontoANewTopicAtOnce() throws Exception {
        for (int round = 0; round < 3; round++) {
            var fresh = topic + "." + round;
            try (var app = new App("KAFKA_BOOTSTRAP_SERVERS=" + Kafka.shared().address(), "ingest.topics.loans=" + fresh)) {
                app.awaitReady();
                var replies = Together.run(16, n -> app.handIn("desk-01", "k-" + n, App.titles(100)));
                assertThat(replies).extracting(App.Reply::status).containsOnly(202);
            }
        }
    }

    private App app(String... more) {
        var settings = new ArrayList<>(List.of("KAFKA_BOOTSTRAP_SERVERS=" + Kafka.shared().address(), "ingest.topics.loans=" + topic));
        settings.addAll(List.of(more));
        return new App(settings.toArray(String[]::new));
    }

    private void make(NewTopic topic) throws Exception {
        admin.createTopics(List.of(topic)).all().get(10, TimeUnit.SECONDS);
    }

    private int partitions() throws Exception {
        return admin.describeTopics(List.of(topic)).allTopicNames().get(10, TimeUnit.SECONDS).get(topic).partitions().size();
    }

    private String retention() throws Exception {
        var resource = new ConfigResource(ConfigResource.Type.TOPIC, topic);
        return admin.describeConfigs(List.of(resource)).all().get(10, TimeUnit.SECONDS).get(resource).get("retention.ms").value();
    }
}
