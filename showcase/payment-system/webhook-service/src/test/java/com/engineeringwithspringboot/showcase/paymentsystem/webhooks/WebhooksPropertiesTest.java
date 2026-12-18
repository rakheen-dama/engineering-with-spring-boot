package com.engineeringwithspringboot.showcase.paymentsystem.webhooks;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Settings that would break a promise stop the service at startup. */
class WebhooksPropertiesTest {

    @Test
    void deliveriesAreKeptLongerThanTheTopicKeepsChanges() {
        assertThatThrownBy(() -> keeping(Duration.ofDays(7))).hasMessageContaining("webhooks.retention");
        assertThatCode(() -> keeping(Duration.ofDays(8))).doesNotThrowAnyException();
    }

    private static WebhooksProperties keeping(Duration retention) {
        return new WebhooksProperties("topic", null, List.of(), 10, Duration.ofSeconds(2), Duration.ofSeconds(5),
                Duration.ofSeconds(2), 15, Duration.ofSeconds(30), Duration.ofHours(6), Duration.ofSeconds(30),
                Duration.ofMillis(250), 64, 3, retention);
    }
}
