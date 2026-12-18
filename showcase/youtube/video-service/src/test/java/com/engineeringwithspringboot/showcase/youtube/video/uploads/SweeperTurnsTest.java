package com.engineeringwithspringboot.showcase.youtube.video.uploads;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.youtube.video.support.Postgres;
import com.engineeringwithspringboot.showcase.youtube.video.support.Redis;
import com.engineeringwithspringboot.showcase.youtube.video.support.SlowStorage;
import com.engineeringwithspringboot.showcase.youtube.video.support.StorageServer;
import com.engineeringwithspringboot.showcase.youtube.video.support.WholeTest;
import java.io.IOException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Storage answers about some clips and not about others: those others don't keep the rest from their turn. */
@DirtiesContext
class SweeperTurnsTest extends WholeTest {

    private static final SlowStorage STORAGE = new SlowStorage();
    private static final Redis REDIS = Redis.own();

    /** A database of its own: the sweepers of other tests' instances reach the real storage. */
    @DynamicPropertySource
    static void ownStores(DynamicPropertyRegistry registry) throws SQLException {
        var database = Postgres.another("videos_turns");
        registry.add("spring.datasource.url", () -> database);
        registry.add("spring.data.redis.port", REDIS::port);
        registry.add("video.storage.endpoint", STORAGE::url);
    }

    @AfterAll
    static void stop() throws IOException {
        STORAGE.close();
        REDIS.stop();
    }

    @Autowired
    Sweeper sweeper;
    @Autowired
    ScheduledAnnotationBeanPostProcessor scheduling;
    private Maker mara;

    /** From here on it sweeps when a test says so. */
    @BeforeEach
    void noSweepInBetween() {
        scheduling.postProcessBeforeDestruction(sweeper, "sweeper");
        jdbc.sql("DELETE FROM clips").update();
        mara = new Maker("mara", api);
    }

    @AfterEach
    void storageIsWellAgain() {
        STORAGE.fail(clip -> false);
    }

    private UUID sent() {
        var clip = mara.open(10);
        mara.send(clip, 1, 10);
        return clip;
    }

    private void set(UUID clip, String status, String since) {
        jdbc.sql("UPDATE clips SET status = ?, changed_at = now() - cast(? AS interval) WHERE id = ?")
                .params(status, since, clip).update();
    }

    @Test
    void oneThatStorageCantAnswerForKeepsNobodyWaiting() {
        var badFinish = clips.in("finishing", "mara");
        var badDiscard = clips.in("discarded", "mara");
        var finish = sent();
        var discard = sent();
        set(badFinish, "finishing", "2 hours");
        set(badDiscard, "discarded", "2 hours");
        set(finish, "finishing", "1 hour");
        set(discard, "discarded", "1 hour");
        STORAGE.fail(List.of(badFinish.toString(), badDiscard.toString())::contains);

        sweeper.sweep();

        assertThat(status(finish)).isEqualTo("uploaded");
        assertThat(StorageServer.hasOpenUpload(discard)).isFalse();
        assertThat(status(badFinish)).isEqualTo("finishing");
        STORAGE.fail(clip -> false);
        sweeper.sweep();
        assertThat(count("SELECT count(*) FROM clips WHERE status = 'discarded' AND upload_id IS NOT NULL")).isZero();
    }

    /** More than one round looks at: the newest gets its turn all the same. */
    @Test
    void overAHundredOfThemHideNobody() {
        var bad = new ArrayList<String>();
        for (int i = 0; i < 101; i++) {
            var clip = clips.in("finishing", "mara");
            set(clip, "finishing", "2 hours");
            bad.add(clip.toString());
        }
        var newest = sent();
        set(newest, "finishing", "11 seconds");
        STORAGE.fail(bad::contains);

        int rounds = 0;
        while (status(newest).equals("finishing") && rounds < 40) {
            sweeper.sweep();
            rounds++;
        }

        assertThat(status(newest)).as("after %d rounds", rounds).isEqualTo("uploaded");
        assertThat(STORAGE.failed()).hasSizeGreaterThan(90);
    }

    /** Then nobody's turn helps, and every question would wait for its 5 s. */
    @Test
    void whenStorageIsReallyAwayTheRoundEndsSoonAndTheNextGoesOnWithOthers() {
        for (int i = 0; i < 8; i++) {
            set(clips.in("finishing", "mara"), "finishing", "2 hours");
            set(clips.in("discarded", "mara"), "discarded", "2 hours");
        }
        STORAGE.fail(clip -> true);
        sweeper.sweep();
        assertThat(STORAGE.failed()).as("three of each").hasSize(6);
        sweeper.sweep();
        assertThat(STORAGE.failed()).as("three others of each").hasSize(12);
    }
}
