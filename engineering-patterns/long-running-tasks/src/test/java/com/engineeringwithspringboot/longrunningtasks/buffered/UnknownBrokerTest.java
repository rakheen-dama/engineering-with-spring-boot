package com.engineeringwithspringboot.longrunningtasks.buffered;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.longrunningtasks.LongTasksProperties;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.core.KafkaAdmin;

/**
 * A broker address that doesn't resolve makes a Kafka client's constructor throw. The wait for the topics logs that and
 * goes on, so an instance with its workers off still starts. (With workers on, the relay's own listener stops the start:
 * a wrong address is a wrong setting, not an outage.)
 */
class UnknownBrokerTest {

    @Test
    void theWaitForTheTopicsDoesNotStopTheStart() {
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
