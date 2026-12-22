package com.engineeringwithspringboot.showcase.strava.companions.people;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.strava.companions.recording.Point;
import com.engineeringwithspringboot.showcase.strava.companions.recording.StateChange.State;
import com.engineeringwithspringboot.showcase.strava.companions.recording.Type;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The people, their friendships and their history are the contract's (contracts/README.md, "The people"). */
class PeopleTest {

    private static final String README = read();

    private static String read() {
        try {
            return Files.readString(Path.of("../contracts/README.md"));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void thePeople() {
        var listed = Pattern.compile("^\\| `([a-z]+)` \\| ([A-Z][a-z]+) \\| ([A-Z]{2}) \\| (RUN|RIDE) \\| [0-3] \\| ([^|]+) \\|", Pattern.MULTILINE)
                .matcher(README).results()
                .map(m -> new Person(m.group(1), m.group(2), m.group(3), Type.valueOf(m.group(4)), m.group(5).equals("companion"))).toList();
        assertThat(People.ALL).hasSize(8).isEqualTo(listed);
    }

    @Test
    void whoSaysYes() {
        var friends = README.substring(README.indexOf("Friends: ada"), README.indexOf("goran asks ada."));
        var expected = new TreeSet<String>();
        Pattern.compile("([a-z]+)\u2013([a-z]+)").matcher(friends).results().forEach(m -> {
            expected.add(m.group(1) + " " + m.group(2));
            expected.add(m.group(2) + " " + m.group(1));
        });
        expected.add("goran ada");
        assertThat(expected).hasSize(13);
        assertThat(People.YESES).extracting(yes -> yes.from() + " " + yes.about()).containsExactlyInAnyOrderElementsOf(expected);
    }

    /** Worked out from the contract's words with Python: h is unsigned. */
    @ParameterizedTest
    @CsvSource({"emil, 2026-12-12, 2026-12-12T14:26:00Z, 26, 01a26aa5-7cc0-7c7b-87be-3783c80da2f6",
            "hana, 2026-12-13, 2026-12-13T10:07:00Z, 28, 01a26ede-b9a0-7d41-9419-b071d81e11df",
            "cleo, 2026-12-15, 2026-12-15T06:10:00Z, 60, 01a27852-76c0-743e-83e3-1c99c3a61d25",
            "emil, 2026-12-17, 2026-12-17T13:23:00Z, 49, 01a2842b-9b20-7e9b-a9bc-75b63f112be1"})
    void aDay(String id, LocalDate day, Instant start, int minutes, String activityId) {
        var activity = History.of(person(id), day).orElseThrow();

        assertThat(activity.id()).hasToString(activityId);
        assertThat(activity.states()).extracting(change -> change.state()).containsExactly(State.STARTED, State.COMPLETE);
        assertThat(activity.states()).extracting(change -> change.at()).containsExactly(start, start.plus(Duration.ofMinutes(minutes)));
        assertThat(activity.size()).isEqualTo(minutes * 60 / (activity.type() == Type.RUN ? 5 : 2) + 1);
        assertThat(activity.points(0, activity.size()).getLast().at()).isEqualTo(activity.lastEntry().toEpochMilli());
        double straight = minutes * 60 * (activity.type() == Type.RUN ? 3 : 8);
        assertThat((double) activity.distanceMeters()).isBetween(straight * 0.95, straight * 1.15);      // GPS adds a little
        var again = History.of(person(id), day).orElseThrow();
        assertThat(again.points(0, again.size())).isEqualTo(activity.points(0, activity.size()));
    }

    @ParameterizedTest
    @CsvSource({"ada, 2026-12-10", "ben, 2026-12-10", "dunja, 2026-12-11", "goran, 2026-12-14", "farah, 2026-12-16"})
    void aDayOff(String id, LocalDate day) {
        assertThat(History.of(person(id), day)).isEmpty();
    }

    @Test
    void coursesStartAtHomeInSixDecimals() {
        for (var person : People.ALL) {
            var way = new Course(person.country(), person.sport(), 7).points(Instant.EPOCH, Duration.ofMinutes(60));
            var home = new Course(person.country(), person.sport(), 8).points(Instant.EPOCH, Duration.ZERO).getFirst();
            assertThat(way.getFirst().lat()).isCloseTo(home.lat(), org.assertj.core.data.Offset.offset(0.001));
            assertThat(way).extracting(Point::lat).allMatch(lat -> Math.round(lat * 1e6) / 1e6 == lat);
        }
    }

    private static Person person(String id) {
        return People.ALL.stream().filter(person -> person.id().equals(id)).findFirst().orElseThrow();
    }
}
