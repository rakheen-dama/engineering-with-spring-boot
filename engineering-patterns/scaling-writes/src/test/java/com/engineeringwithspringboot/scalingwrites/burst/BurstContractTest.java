package com.engineeringwithspringboot.scalingwrites.burst;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.scalingwrites.EngagementContractSupport;
import com.engineeringwithspringboot.scalingwrites.Race;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.test.context.TestPropertySource;

/**
 * Episode 3. A Black-Friday burst: far more likes at once than the database has connections.
 * No like may be turned away, and every like we accepted must end up counted.
 *
 * <p>Demo knob: this context gets a deliberately small pool (4 connections, give up after
 * 250 ms) so a laptop shows what a production pool shows at a much bigger burst.
 */
@TestPropertySource(properties = {
        "spring.datasource.hikari.maximum-pool-size=4",
        "spring.datasource.hikari.connection-timeout=250"
})
public abstract class BurstContractTest extends EngagementContractSupport {

    static final int BURST = 2_000;
    static final int POSTS = 20;

    @Test
    void aBurstIsAbsorbed_andEveryAcceptedLikeIsCounted() throws Exception {
        var posts = createPosts(POSTS);

        var outcomes = Race.run(BURST, i -> strategy().like(posts.get(i % POSTS)));
        long accepted = Race.values(outcomes).size();
        long rejected = Race.failures(outcomes);

        assertThat(rejected)
                .as("likes rejected during a burst of %d (first error: %s)", BURST, firstError(outcomes))
                .isZero();
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() ->
                assertThat(posts.stream().mapToLong(post -> strategy().likes(post)).sum())
                        .as("likes counted in Postgres")
                        .isEqualTo(accepted));
    }

    private static String firstError(java.util.List<? extends Race.Outcome<?>> outcomes) {
        return outcomes.stream()
                .filter(o -> o instanceof Race.Failure<?>)
                .map(o -> ((Race.Failure<?>) o).exception())
                .map(e -> NestedExceptionUtils.getMostSpecificCause(e).getMessage())
                .findFirst().orElse("none");
    }
}
