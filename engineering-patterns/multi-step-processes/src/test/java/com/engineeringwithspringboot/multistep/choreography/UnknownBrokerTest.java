package com.engineeringwithspringboot.multistep.choreography;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * A broker address that doesn't resolve makes a Kafka client's constructor throw. Waiting for the topics must not turn
 * that into an app that can't start: what doesn't use Kafka still works.
 */
class UnknownBrokerTest {

    @Test
    void theAppStartsWithoutABrokerItCanFind() {
        new ApplicationContextRunner()
                .withBean(KafkaTemplate.class, () -> mock(KafkaTemplate.class))
                .withBean(JsonMapper.class, () -> JsonMapper.builder().build())
                .withBean(KafkaAdmin.class, () -> new KafkaAdmin(Map.of("bootstrap.servers", "no-such-broker.invalid:9092")))
                .withUserConfiguration(OrderEvents.class)
                .run(context -> assertThat(context).hasNotFailed());
    }
}
