package com.engineeringwithspringboot.ml.featureengineering.freshness;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.ml.featureengineering.FeatureEngineeringTest;
import com.engineeringwithspringboot.ml.featureengineering.serving.DailyBatchSource;
import com.engineeringwithspringboot.ml.featureengineering.serving.Scorer;
import com.engineeringwithspringboot.ml.featureengineering.store.OnlineStore;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 1: a fast signal needs a fast pipeline.
 *
 * <p>A borderline post: a month-old account with 50 followers and a clean record (six posts decided, none taken
 * down) uploads at 22:00 UTC, and the post is served one view a minute. The model scores it low (about 0.01):
 * nothing yet says it is harmful. At 02:00 viewers start reporting it, one report a minute for 30 minutes. Before
 * every view the server scores the post with the source under test; once flagged, it stops being served. The
 * nightly batch runs at 00:00, between the upload and the reports. The clock is simulated: every time is explicit.
 * (A post the model is sure about either way doesn't need fresh features; a borderline one does.)
 *
 * <p>Contract: at most {@value #MAX_VIEWS_AFTER_BURST} views are served after the reports start, and the post is
 * not flagged before they do.
 */
@FeatureEngineeringTest
abstract class FreshnessContract {

    static final int MAX_VIEWS_AFTER_BURST = 20;
    static final long UPLOAD = Instant.parse("2026-02-02T22:00:00Z").getEpochSecond();
    static final long BURST = UPLOAD + 4 * 3600;
    static final long BURST_END = BURST + 30 * 60;
    static final long MIDNIGHT = Instant.parse("2026-02-03T00:00:00Z").getEpochSecond();
    static final long HORIZON = UPLOAD + 24 * 3600;

    @Autowired OnlineStore store;
    @Autowired Scorer scorer;
    @Autowired DailyBatchSource dailyBatch;
    @Autowired RedisCommands<String, String> redis;

    abstract String source();

    @Test
    void aReportBurstStopsTheViewsWithinTwenty() {
        redis.flushall();
        store.registerCreator("newish", 50, UPLOAD - 30L * 86_400, "d-newish");
        for (int i = 0; i < 6; i++) store.recordDecision("newish", false);
        store.uploadPost("clip", "newish", UPLOAD, 0.4);

        boolean batchRan = false;
        int viewsAfterBurst = 0;
        Long flaggedAt = null, firstReportAt = null;
        for (long t = UPLOAD + 30; t < HORIZON; t += 60) {
            if (!batchRan && t >= MIDNIGHT) {
                dailyBatch.run(MIDNIGHT);
                batchRan = true;
            }
            if (scorer.score("clip", t, source(), "unguarded").flagged()) {
                flaggedAt = t;
                break;
            }
            store.recordEvent("clip", "view", t, "v" + t);
            if (t >= BURST) viewsAfterBurst++;
            if (t >= BURST && t < BURST_END) {
                store.recordEvent("clip", "report", t + 10, "r" + t);
                if (firstReportAt == null) firstReportAt = t + 10;
            }
        }

        System.out.printf("%s: %d views served after the reports started; flagged %s%n", source(), viewsAfterBurst,
                flaggedAt == null ? "never (24 h)" : (flaggedAt - BURST) / 60 + " min after the first report");
        assertThat(flaggedAt == null || (firstReportAt != null && flaggedAt > firstReportAt))
                .as("flagged before any report, at %s", flaggedAt == null ? null : Instant.ofEpochSecond(flaggedAt))
                .isTrue();
        assertThat(viewsAfterBurst)
                .as("views served after the reports started (source %s)", source())
                .isLessThanOrEqualTo(MAX_VIEWS_AFTER_BURST);
    }
}
