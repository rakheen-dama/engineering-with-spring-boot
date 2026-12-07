package com.engineeringwithspringboot.scalingwrites.writecost;

import com.engineeringwithspringboot.scalingwrites.EngagementContractSupport;
import com.engineeringwithspringboot.scalingwrites.PgStats;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

/**
 * Episodes 1-2. Counts must be exact, and each write must be cheap for the database, measured
 * the way Postgres sees it: WAL bytes per event, and the share of updates that were HOT (no
 * index writes). Both numbers are deterministic, so the test does not depend on timing.
 */
public abstract class WriteCostContractTest extends EngagementContractSupport {

    static final int POSTS = 100;
    static final int ROUNDS = 10;

    /** WAL budget per like or view. Measured numbers are in the module README. */
    static final double MAX_WAL_BYTES_PER_EVENT = 300;

    /** At least this share of updates must be HOT. */
    static final double MIN_HOT_RATIO = 0.9;

    @Test
    void everyLikeAndViewIsCounted_andEachOneIsCheapToWrite() {
        var posts = createPosts(POSTS);

        // Warm-up: the first change to a page after a checkpoint logs the whole 8 KB page.
        // Touch every post once so the measured rounds see steady-state costs.
        posts.forEach(post -> {
            strategy().like(post);
            strategy().view(post);
        });

        var before = PgStats.take(dataSource);
        for (int round = 0; round < ROUNDS; round++) {
            for (long post : posts) {
                strategy().like(post);
                strategy().view(post);
            }
        }
        long events = 2L * POSTS * ROUNDS;
        var cost = PgStats.take(dataSource, before, events).minus(before);

        double walPerEvent = (double) cost.walBytes() / events;
        System.out.printf("[%s] WAL %.0f B/event, HOT %.0f%% of %d updates, %d inserts%n",
                strategyKey(), walPerEvent, 100 * cost.hotRatio(), cost.updates(), cost.inserts());

        var softly = new SoftAssertions();
        for (long post : posts) {
            softly.assertThat(strategy().likes(post)).as("likes on post %d", post).isEqualTo(ROUNDS + 1);
            softly.assertThat(strategy().views(post)).as("views on post %d", post).isEqualTo(ROUNDS + 1);
        }
        softly.assertThat(cost.rowWrites())
                .as("row writes Postgres reported (if this is short, the statistics never arrived)")
                .isGreaterThanOrEqualTo(events);
        softly.assertThat(walPerEvent)
                .as("WAL bytes written per like or view")
                .isLessThanOrEqualTo(MAX_WAL_BYTES_PER_EVENT);
        softly.assertThat(cost.hotRatio())
                .as("share of updates that were HOT (no new index entries)")
                .isGreaterThanOrEqualTo(MIN_HOT_RATIO);
        softly.assertAll();
    }
}
