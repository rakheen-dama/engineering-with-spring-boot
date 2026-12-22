package com.engineeringwithspringboot.showcase.strava.activity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.activity.support.ActivityTest;
import com.engineeringwithspringboot.showcase.strava.activity.support.Api;
import com.engineeringwithspringboot.showcase.strava.activity.support.Kafka;
import com.engineeringwithspringboot.showcase.strava.activity.support.Recording;
import com.engineeringwithspringboot.showcase.strava.activity.support.Together;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.core.env.ConfigurableEnvironment;

/** A second instance on the same stores, with its own jobs. Whom a request reaches makes no difference. */
class TwoInstancesTest extends ActivityTest {

    @Autowired
    ConfigurableEnvironment environment;

    @Test
    void oneServiceInTwoProcesses() {
        var arguments = new ArrayList<>(List.of("--spring.config.name=" + ActivityApplication.CONFIG_NAME, "--server.port=0",
                "--management.server.port=0", "--LOG_FORMAT=", "--management.tracing.export.enabled=false", "--activity.sweep-cron=-"));
        for (var name : new String[] {"ACTIVITY_DB_URLS", "ACTIVITY_DB_PASSWORD", "KAFKA_BOOTSTRAP_SERVERS", "STORAGE_URL",
                "ACTIVITY_STORAGE_SECRET", "GATEWAY_TO_ACTIVITY_TOKEN", "ARCHIVE_CRON"}) {
            arguments.add("--" + name + "=" + environment.getProperty(name));
        }
        try (var second = new SpringApplicationBuilder(ActivityApplication.class).run(arguments.toArray(String[]::new))) {
            var other = new Api(Integer.parseInt(second.getEnvironment().getProperty("local.server.port")));
            for (int round = 0; round < 3; round++) {
                var ada = athlete();
                var run = Recording.run(round, 800, hoursAgo(3));
                Together.run(8, i -> (i % 2 == 0 ? api : other).points(ada, run, 100 * i, 100).ok());
                assertThat(Together.run(6, i -> (i % 2 == 0 ? api : other).complete(ada, run)).stream()
                        .filter(a -> a.status() == 200 && a.fact("saved") != null)).hasSize(1);
                Together.run(6, i -> (i % 2 == 0 ? api : other).patch(ada, Api.path(ada, run.id()), "{\"type\":\"RIDE\"}"));
                assertThat(other.activity(ada, ada, run.id()).number("version")).isEqualTo(2);
                assertThat(chunks(ada)).isZero();

                await("both relays").atMost(Duration.ofSeconds(30)).until(() -> count(ada, "SELECT count(*) FROM outbox") == 0);
                assertThat(Kafka.shared().read("fellmark.activities").stream().filter(m -> m.key().equals(ada))
                        .map(m -> Api.JSON.readTree(m.value()).required("version").asInt())).containsExactly(1, 2);
            }
        }
    }
}
