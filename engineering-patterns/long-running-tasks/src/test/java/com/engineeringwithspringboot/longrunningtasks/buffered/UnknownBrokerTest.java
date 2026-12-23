package com.engineeringwithspringboot.longrunningtasks.buffered;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.longrunningtasks.LongTasksProperties;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.core.KafkaAdmin;

/**
 * A broker address that doesn't resolve makes a Kafka client's constructor throw. Waiting for the topics must not turn
 * that into an app that can't start: what doesn't use Kafka still works.
 */
class UnknownBrokerTest {

    @Test
    void theAppStartsWithoutABrokerItCanFind() {
        new ApplicationContextRunner()
                .withUserConfiguration(Properties.class)
                .withBean(KafkaAdmin.class, () -> new KafkaAdmin(Map.of("bootstrap.servers", "no-such-broker.invalid:9092")))
                .withUserConfiguration(KafkaConfig.class)
                .run(context -> assertThat(context).hasNotFailed());
    }

    @EnableConfigurationProperties(LongTasksProperties.class)
    static class Properties {
    }
}
