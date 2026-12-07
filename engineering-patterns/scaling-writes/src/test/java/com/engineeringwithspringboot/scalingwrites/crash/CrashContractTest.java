package com.engineeringwithspringboot.scalingwrites.crash;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.scalingwrites.EngagementContractSupport;
import com.engineeringwithspringboot.scalingwrites.Race;
import com.engineeringwithspringboot.scalingwrites.support.CrashSwitch;
import com.engineeringwithspringboot.scalingwrites.support.CrashSwitch.Moment;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 4. The writer dies while it holds a batch of likes it has already acknowledged.
 * Every acknowledged like must still be counted, exactly once.
 */
public abstract class CrashContractTest extends EngagementContractSupport {

    static final int LIKES = 500;
    static final int POSTS = 10;

    @Autowired
    protected CrashSwitch crashes;

    @Test
    void aCrashBeforeTheBatchCommits_losesNoAcknowledgedLike() throws Exception {
        assertSurvivesCrash(Moment.BEFORE_COMMIT);
    }

    protected void assertSurvivesCrash(Moment moment) throws Exception {
        var posts = createPosts(POSTS);
        crashes.arm(strategyKey(), moment);

        var outcomes = Race.run(LIKES, i -> strategy().like(posts.get(i % POSTS)));
        long acknowledged = Race.values(outcomes).size();
        assertThat(Race.failures(outcomes)).as("likes rejected").isZero();
        await().atMost(Duration.ofSeconds(30))
                .alias("the writer crashed")
                .until(() -> !crashes.isArmed(strategyKey(), moment));

        // Converge to the acknowledged total, then stay there (a replay would overshoot).
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(counted(posts)).as("likes counted after the crash").isEqualTo(acknowledged));
        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(counted(posts)).as("likes counted after the crash").isEqualTo(acknowledged));
    }

    private long counted(List<Long> posts) {
        return posts.stream().mapToLong(post -> strategy().likes(post)).sum();
    }
}
