package com.engineeringwithspringboot.showcase.youtube.video.positions;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.youtube.video.support.Together;
import com.engineeringwithspringboot.showcase.youtube.video.support.WholeTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;

/** From Redis to Postgres: nothing is lost on the way, whatever happens in between. */
class FlusherTest extends WholeTest {

    private static final String UNSAVED = "positions:unsaved";

    @Autowired
    Flusher flusher;
    @Autowired
    LivePositions live;
    @Autowired
    PositionTable table;
    @Autowired
    ScheduledAnnotationBeanPostProcessor scheduling;

    /** From here on it flushes when a test says so. */
    @BeforeEach
    void noFlushInBetween() {
        scheduling.postProcessBeforeDestruction(flusher, "flusher");
        flush();
    }

    @Test
    void aPositionHasNoTtlUntilPostgresHasIt() {
        var clip = clips.ready("mara");
        var key = "position:" + clip + ":ines";
        api.report("ines", clip, 1, 1, 10);
        assertThat(redis().commands().ttl(key)).as("never thrown away").isEqualTo(-1);
        assertThat(redis().commands().zscore(UNSAVED, clip + ":ines")).isNotNull();

        flush();
        assertThat(redis().commands().ttl(key)).isPositive();
        assertThat(redis().commands().zscore(UNSAVED, clip + ":ines")).isNull();

        api.report("ines", clip, 1, 2, 15);
        assertThat(redis().commands().ttl(key)).as("the new one isn't saved yet").isEqualTo(-1);
        flush();
        assertThat(saved(clip, "ines")).isEqualTo(15);
    }

    /** A report comes while Postgres is being written. It must not count as saved. */
    @Test
    void aReportDuringTheFlushIsTheNextFlushes() {
        var clip = clips.ready("mara");
        var place = new Place("ines", clip);
        api.report("ines", clip, 1, 1, 10);
        var read = live.find(List.of(place));
        table.save(read);
        api.report("ines", clip, 1, 2, 60);                          // here
        live.settle(List.of(place), table.find(List.of(place)));

        assertThat(redis().commands().ttl("position:" + clip + ":ines")).isEqualTo(-1);
        assertThat(redis().commands().zscore(UNSAVED, place.member())).isNotNull();
        flush();
        assertThat(saved(clip, "ines")).isEqualTo(60);
        assertThat(redis().commands().ttl("position:" + clip + ":ines")).isPositive();
    }

    /** The process died after writing and before saying so. The next one, or another instance, does it again. */
    @Test
    void whatAProcessThatDiedHadWrittenIsSettledByTheNext() {
        var clip = clips.ready("mara");
        var place = new Place("ines", clip);
        api.report("ines", clip, 1, 1, 10);
        table.save(live.find(List.of(place)));
        flush();
        assertThat(redis().commands().zscore(UNSAVED, place.member())).isNull();
        assertThat(saved(clip, "ines")).isEqualTo(10);
    }

    /** Many people reporting while two instances flush: in the end Postgres has everybody's last position. */
    @Test
    void reportsAndTwoFlushersAtOnce() {
        var people = List.of("mara", "tomas", "ines", "wil");
        var watched = IntStream.range(0, 4).mapToObj(i -> clips.ready("mara")).toList();
        var done = new AtomicBoolean();
        var flushing = Together.start(2, i -> {
            int rounds = 0;
            while (!done.get()) {
                flush();
                rounds++;
            }
            return rounds;
        });
        try {
            Together.run(16, i -> {
                for (int order = 1; order <= 40; order++) {
                    assertThat(api.report(people.get(i % 4), watched.get(i / 4), 1, order, order).text("result")).isEqualTo("saved");
                }
                return null;
            });
        } finally {
            done.set(true);
        }
        assertThat(Together.results(flushing)).allMatch(rounds -> rounds > 1);
        flush();
        for (int i = 0; i < 16; i++) {
            assertThat(saved(watched.get(i / 4), people.get(i % 4))).isEqualTo(40);
            assertThat(redis().commands().ttl("position:" + watched.get(i / 4) + ":" + people.get(i % 4))).isPositive();
        }
        assertThat(redis().commands().zcard(UNSAVED)).isZero();
    }

    /** More than one batch: one statement each, and every position written once. */
    @Test
    void aThousandAndMore() {
        var ids = new ArrayList<UUID>();
        for (int i = 0; i < 1_100; i++) {
            ids.add(UUID.randomUUID());
        }
        jdbc.sql("""
                INSERT INTO clips (id, maker, title, summary, status, size_bytes, fingerprint, uploaded_at, ready_at,
                                   length_seconds, published, processing)
                SELECT i, 'mara', 'One of many', '', 'ready', 1, repeat('0', 64), now(), now() - interval '300 days', 90, '{}', '{}'
                FROM unnest(?) AS i""")
                .param(new SqlArrayValue("uuid", ids.toArray())).update();
        ids.forEach(id -> live.report(new Place("wil", id), 1, 1, 5, Optional.empty()));
        assertThat(live.unsavedBefore(Long.MAX_VALUE, 500)).hasSize(500);
        Together.run(2, i -> {
            flush();
            return null;
        });
        assertThat(count("SELECT count(*) FROM positions WHERE person = 'wil' AND clip_id = ANY (?)",
                new SqlArrayValue("uuid", ids.toArray()))).isEqualTo(1_100);
        assertThat(redis().commands().zcard(UNSAVED)).isZero();
        jdbc.sql("DELETE FROM clips WHERE title = 'One of many'").update();
    }

    /** Redis lost everything and got an older report before Postgres was asked: Postgres keeps what it has. */
    @Test
    void whatPostgresKnowsBetterIsNeverOverwritten() {
        var clip = clips.ready("mara");
        jdbc.sql("INSERT INTO positions VALUES ('ines', ?, 7, 3, 70, now())").param(clip).update();
        live.report(new Place("ines", clip), 6, 9, 20, Optional.empty());

        flush();

        assertThat(saved(clip, "ines")).isEqualTo(70);
        assertThat(redis().commands().exists("position:" + clip + ":ines")).as("loaded again when somebody asks").isZero();
        assertThat(api.report("ines", clip, 6, 10, 25).text("result")).isEqualTo("superseded");
    }

    @Test
    void aPositionOfAClipThatIsGoneIsDroppedAndHoldsNobodyUp() {
        var gone = new Place("ines", UUID.randomUUID());
        var clip = clips.ready("mara");
        live.report(gone, 1, 1, 5, Optional.empty());
        api.report("ines", clip, 1, 1, 10);

        flush();

        assertThat(saved(clip, "ines")).isEqualTo(10);
        assertThat(redis().commands().exists("position:" + gone.member())).isZero();
        assertThat(redis().commands().zcard(UNSAVED)).isZero();
    }

    @Test
    void positionsAreForgottenAfterAYear() {
        var clip = clips.ready("mara");
        jdbc.sql("INSERT INTO positions VALUES ('ines', ?, 1, 1, 10, now() - interval '366 days'),"
                + " ('wil', ?, 1, 1, 10, now() - interval '364 days')").params(clip, clip).update();
        new Retention(table).forget();
        assertThat(count("SELECT count(*) FROM positions WHERE clip_id = ?", clip)).isEqualTo(1);
        assertThat(saved(clip, "wil")).isEqualTo(10);
    }

    /** A flush takes what was unsaved before the millisecond it starts in, so what a test has just reported must be older. */
    private void flush() {
        long reported = live.now();
        while (live.now() == reported) {
            Thread.onSpinWait();
        }
        flusher.flush();
    }

    private double saved(UUID clip, String person) {
        return jdbc.sql("SELECT position FROM positions WHERE clip_id = ? AND person = ?").params(clip, person)
                .query(Double.class).single();
    }
}
