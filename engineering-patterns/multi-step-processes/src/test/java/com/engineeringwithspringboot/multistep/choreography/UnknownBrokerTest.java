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
 * A broker address that doesn't resolve makes a Kafka client's constructor throw. The wait for the topics logs that and
 * goes on: it adds no failure of its own. (The workers' listeners, not loaded here, do stop the start: a wrong address
 * is a wrong setting, not an outage.)
 */
class UnknownBrokerTest {

    @Test
    void theWaitForTheTopicsDoesNotStopTheStart() {
        new ApplicationContextRunner()
                .withBean(KafkaTemplate.class, () -> mock(KafkaTemplate.class))
                .withBean(JsonMapper.class, () -> JsonMapper.builder().build())
                .withBean(KafkaAdmin.class, () -> new KafkaAdmin(Map.of("bootstrap.servers", "no-such-broker.invalid:9092")))
                .withUserConfiguration(OrderEvents.class)
                .run(context -> assertThat(context).hasNotFailed());
    }
}
