package com.engineeringwithspringboot.showcase.strava.companions.recording;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.strava.companions.people.Course;
import com.engineeringwithspringboot.showcase.strava.companions.recording.StateChange.State;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What is still there after a phone has died, wherever it was. */
class JournalTest {

    private static final Instant START = Instant.parse("2026-12-01T07:00:00Z");
    private static final Duration EVERY = Duration.ofSeconds(8);
    private static final List<Point> RIDE = new Course("GB", Type.RIDE, 1).points(START, Duration.ofMinutes(10));      // every 2 s

    @TempDir
    Path folder;
    private Recording recording;
    private Journal journal;

    @BeforeEach
    void start() {
        recording = new Recording(ActivityIds.newAt(START.toEpochMilli()), "dunja", Type.RIDE, true, START);
        journal = Journal.start(folder, EVERY, recording);
    }

    /** At any moment: never more than the last 10 s, and nothing from before them. */
    @Test
    void aDeadPhoneHasLostLessThanTenSeconds() {
        for (int i = 0; i < RIDE.size(); i++) {
            journal.position(RIDE.get(i));
            var kept = found().getFirst().recording();
            assertThat(kept.state()).isEqualTo(State.STARTED);
            assertThat(points(kept)).isEqualTo(RIDE.subList(0, kept.size()));
            if (kept.size() <= i) {
                assertThat(RIDE.get(i).at() - RIDE.get(kept.size()).at()).as("age of the oldest that is lost").isLessThan(10_000);
            }
        }
        assertThat(files()).hasSize(1);
    }

    @Test
    void aButtonIsWrittenAtOnce() {
        journal.position(RIDE.get(0));
        journal.position(RIDE.get(1));
        journal.finish(START.plusSeconds(3));

        var kept = found().getFirst().recording();
        assertThat(points(kept)).hasSize(2);
        assertThat(kept.states()).isEqualTo(recording.states()).hasSize(2);
        assertThat(kept.distanceMeters()).isEqualTo(recording.distanceMeters());
    }

    /** Power went in the middle of a write, at any byte of it. What follows is recorded, and readable after the next crash too. */
    @Test
    void aTornLineIsDroppedAndWrittenOver() throws IOException {
        RIDE.subList(0, 6).forEach(journal::position);
        var whole = Files.readAllBytes(file());
        var text = new String(whole, StandardCharsets.US_ASCII);
        int start = text.indexOf('\n', text.indexOf('\n') + 1) + 1;                       // after A and S
        for (int cut = start; cut <= whole.length; cut++) {
            Files.write(file(), Arrays.copyOf(whole, cut));
            int lines = (int) text.substring(start, cut).chars().filter(c -> c == '\n').count();

            var again = found().getFirst();
            assertThat(points(again.recording())).as("cut at byte %s", cut).isEqualTo(RIDE.subList(0, lines));
            RIDE.subList(10, 20).forEach(again::position);
            again.finish(START.plusSeconds(60));

            var last = found().getFirst().recording();
            assertThat(points(last).subList(lines, lines + 10)).isEqualTo(RIDE.subList(10, 20));
            assertThat(last.states()).hasSize(2);
        }
    }

    /** A file system that had made the file longer but not yet filled it. */
    @Test
    void zerosAtTheEndAreATornLine() throws IOException {
        RIDE.subList(0, 5).forEach(journal::position);
        var whole = Files.readAllBytes(file());
        Files.write(file(), Arrays.copyOf(whole, whole.length + 500));

        assertThat(points(found().getFirst().recording())).isEqualTo(RIDE.subList(0, 5));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "A not-an-id dunja RUN true\n", "A {id} dunja RIDE true\n", "A {id} dunja RIDE true\nS STAR",
            "A {id} dunja RIDE true\nS STARTED 1796108400000\nP 54.6 -3.1\n", "A {id} dunja RIDE true\nS STARTED 1796108400000\nX\n",
            "A {id} dunja RIDE true\nS STARTED 1796108400000\nP 954.6 -3.1 1796108402000\n", "A {id} dunja RIDE true\nS PAUSED 1\n",
            "A {id} dunja RIDE true\nS STARTED 1796108400000\nP 54.6 -3.1 1796108402000\nP 54.6 -3.1 1796108402000\n",
            "A {id} emil RIDE true\nS STARTED 1796108400000\n", "\u00ff\u00fe\u0000\n\u00c3\n"})
    void aFileThatMakesNoSenseIsPutAsideAndTheOthersOpen(String content) throws IOException {
        var damaged = folder.resolve("dunja~01a23067-3580-7000-8000-00000000a0da.journal");
        var bytes = content.replace("{id}", "01a23067-3580-7000-8000-00000000a0da").getBytes(StandardCharsets.ISO_8859_1);
        Files.write(damaged, bytes);

        assertThat(found()).singleElement().satisfies(found -> assertThat(found.recording().id()).isEqualTo(recording.id()));
        assertThat(damaged).doesNotExist();
        assertThat(damaged.resolveSibling(damaged.getFileName() + ".damaged")).hasBinaryContent(bytes);
        assertThat(found()).hasSize(1);
    }

    @Test
    void aRefusalIsRememberedAndTheCopyKept() {
        RIDE.subList(0, 3).forEach(journal::position);
        journal.finish(START.plusSeconds(9));
        journal.refused("not-yours");

        var again = found().getFirst();
        assertThat(again.isRefused()).isTrue();
        assertThat(points(again.recording())).hasSize(3);
        journal.forget();
        assertThat(files()).isEmpty();
    }

    /** No room, for a while: the recording goes on, and the next write brings everything. */
    @Test
    void aWriteThatFailsIsMadeUpFor() throws IOException {
        RIDE.subList(0, 10).forEach(journal::position);
        int before = found().getFirst().recording().size();
        assertThat(file().toFile().setWritable(false)).isTrue();
        RIDE.subList(10, 30).forEach(journal::position);
        assertThat(file().toFile().setWritable(true)).isTrue();
        assertThat(found().getFirst().recording().size()).isEqualTo(before);
        Files.writeString(file(), "P 54.6 -3", java.nio.file.StandardOpenOption.APPEND);             // what the failed one has left

        journal.position(RIDE.get(30));

        assertThat(points(found().getFirst().recording())).isEqualTo(RIDE.subList(0, 31));
    }

    @Test
    void ifTheStartCannotBeStoredNothingHasStarted() {
        var other = new Recording(ActivityIds.newAt(START.toEpochMilli()), "emil", Type.RIDE, true, START);
        assertThatThrownBy(() -> Journal.start(folder.resolve("nowhere"), EVERY, other)).isInstanceOf(UncheckedIOException.class);
    }

    @Test
    void whatWaitsInMemoryIsWrittenWhenTheAppIsClosed() {
        RIDE.subList(0, 3).forEach(journal::position);
        assertThat(found().getFirst().recording().size()).isZero();
        journal.flush();
        assertThat(found().getFirst().recording().size()).isEqualTo(3);
    }

    private List<Journal> found() {
        return Journal.found(folder, EVERY, "dunja");
    }

    private static List<Point> points(Recording recording) {
        return recording.points(0, recording.size());
    }

    private Path file() {
        return folder.resolve("dunja~" + recording.id() + ".journal");
    }

    private List<Path> files() {
        try (var files = Files.list(folder)) {
            return files.toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
