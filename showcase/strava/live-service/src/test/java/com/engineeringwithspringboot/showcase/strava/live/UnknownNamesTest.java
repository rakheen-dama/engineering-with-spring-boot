package com.engineeringwithspringboot.showcase.strava.live;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.strava.live.support.Api;
import com.engineeringwithspringboot.showcase.strava.live.support.LiveTest;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

/** Under compose a container that is down has no name in DNS. That doesn't end the start either. */
@DirtiesContext
@TestPropertySource(properties = {"spring.kafka.bootstrap-servers=kafka.invalid:9092", "live.redis.host=redis.invalid"})
class UnknownNamesTest extends LiveTest {

    @Test
    void itRuns() {
        assertThat(new Api(managementPort).get(null, "/actuator/health/liveness").status()).isEqualTo(200);
        isProblem(api.get("ada", "/api/live"), 503, "live-unavailable");
    }
}
