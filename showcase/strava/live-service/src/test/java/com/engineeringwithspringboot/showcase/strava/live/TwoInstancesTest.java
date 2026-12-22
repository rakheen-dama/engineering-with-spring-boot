package com.engineeringwithspringboot.showcase.strava.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.live.support.Api;
import com.engineeringwithspringboot.showcase.strava.live.support.LiveTest;
import com.engineeringwithspringboot.showcase.strava.live.support.Redis;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Two instances on the same Redis and topic: it makes no difference whom a request reaches, also after a loss. */
@DirtiesContext
class TwoInstancesTest extends LiveTest {

    private static final Redis REDIS = Redis.notStarted();

    @DynamicPropertySource
    static void own(DynamicPropertyRegistry registry) {
        REDIS.start();
        registry.add("live.redis.port", REDIS::port);
        ownTopic(registry);
    }

    @AfterAll
    static void stop() {
        REDIS.stop();
    }

    @Autowired
    ConfigurableEnvironment environment;

    @Override
    protected Redis redis() {
        return REDIS;
    }

    @Test
    void oneServiceInTwoProcesses() {
        var arguments = new ArrayList<>(List.of("--spring.config.name=live-service", "--server.port=0",
                "--management.server.port=0", "--LOG_FORMAT=", "--management.tracing.export.enabled=false"));
        for (var name : List.of("REDIS_HOST", "live.redis.port", "LIVE_REDIS_PASSWORD", "spring.kafka.bootstrap-servers",
                "GATEWAY_TO_LIVE_TOKEN", "live.topics.friendships", "spring.kafka.consumer.group-id")) {
            arguments.add("--" + name + "=" + environment.getProperty(name));
        }
        var ada = somebody("ada");
        var ben = somebody("ben");
        var hal = somebody("hal");
        try (var second = new SpringApplicationBuilder(LiveApplication.class).run(arguments.toArray(String[]::new))) {
            var other = new Api(Integer.parseInt(second.getEnvironment().getProperty("local.server.port")));
            awaitCopied();
            friends(ada, ben);
            friends(ada, hal);
            says(ada, hal, false);
            awaitApplied();
            var ride = newActivity();
            for (int round = 0; round < 3; round++) {
                REDIS.commands().flushall();
                int metres = round;
                await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(20)).until(() -> {
                    share(ada, update(ride, "RECORDING", metres, 0, 2));
                    for (var instance : List.of(api, other)) {
                        assertThat(instance.get(hal, "/api/athletes/" + ada + "/live").status()).isNotEqualTo(200);
                        assertThat(instance.get(ben, "/api/athletes/" + ada + "/live").code()).isIn("being-rebuilt", null);
                    }
                    return api.get(ben, "/api/athletes/" + ada + "/live").status() == 200;
                });
                assertThat(seqs(other.get(ben, "/api/athletes/" + ada + "/live"))).containsExactly(0, 1);
            }
        }
    }
}
