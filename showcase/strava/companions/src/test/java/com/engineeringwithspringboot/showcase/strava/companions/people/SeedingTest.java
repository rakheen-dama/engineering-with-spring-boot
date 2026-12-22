package com.engineeringwithspringboot.showcase.strava.companions.people;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.companions.support.App;
import com.engineeringwithspringboot.showcase.strava.companions.support.PublicApi;
import com.engineeringwithspringboot.showcase.strava.companions.support.PublicApi.Reply;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The people come once, their history at every start, whatever is interrupted on the way. */
class SeedingTest {

    private final PublicApi api = new PublicApi();

    @TempDir
    Path folder;

    @AfterEach
    void close() {
        api.close();
    }

    @Test
    void everythingIsThereAndASecondStartAddsNothing() {
        try (var app = new App(api, folder).seeded()) {
            assertEverythingIsThere();
            assertThat(api.yeses.values()).as("each said once").containsOnly(1);
            assertThat(app.companion("dunja").get("unsaved").asInt()).isZero();
        }
        api.yeses.remove("ada dunja");                                    // withdrawn since
        api.requests.clear();
        int there = api.saved.size();

        try (var again = new App(api, folder).seeded()) {
            assertThat(api.yeses).doesNotContainKey("ada dunja");
            assertThat(api.saved).hasSize(there);
            assertThat(api.requests("PUT", "/api/(friends|athletes)/[a-z]+")).isEmpty();
            assertThat(api.requests("PUT", ".*/points/.*")).as("asked first").isEmpty();
            assertThat(api.requests("PUT", ".*/activities/[^/]*")).hasSize(there);
        }
    }

    /** Each activity has an address of its own: as a label, every one would be a new series for Prometheus, for good. */
    @Test
    void addressesAreNoLabelsOfTheMetrics() {
        try (var app = new App(api, folder).seeded()) {
            assertThat(app.context.getBean(MeterRegistry.class).find("http.client.requests").timers())
                    .isNotEmpty().extracting(timer -> timer.getId().getTag("uri")).containsOnly("none");
        }
    }

    /** Fellmark goes away after two more requests each time, and the phones die with it. */
    @Test
    void interruptedAnywhereItGoesOnWhereItStopped() throws IOException {
        for (int after = 0; after < 14; after++) {
            var left = new AtomicInteger(after == 0 ? 0 : 2);
            api.instead = request -> request.method().equals("GET") || left.getAndDecrement() > 0 ? null : Reply.NONE;
            int before = api.requests.size();
            try (var app = new App(api, folder)) {
                await().until(() -> left.get() < 0 && api.requests.size() > before);
                assertThat(app.companions().get("seeded").asBoolean()).isFalse();
            }
            if (after == 12) {
                assertThat(api.yeses).containsKey("ben dunja");
                api.yeses.remove("ben dunja");                            // withdrawn while the rest is still to come
            }
        }
        api.instead = request -> null;
        try (var app = new App(api, folder).seeded()) {
            assertThat(api.yeses).doesNotContainKey("ben dunja");
            api.yeses.put("ben dunja", 1);
            assertEverythingIsThere();
            assertThat(api.yeses.values()).containsOnly(1);
        }
        try (var files = Files.list(folder)) {
            assertThat(files).extracting(file -> file.getFileName().toString()).containsExactly("seeded");
        }
    }

    /** An answer that got lost: said a second time, which changes nothing. */
    @Test
    void lostAnswersAreNoProblem() {
        var lost = new TreeSet<String>();
        api.lose = request -> {
            synchronized (lost) {
                return lost.add(request.who() + request.method() + request.path());
            }
        };
        try (var app = new App(api, folder).seeded()) {
            assertEverythingIsThere();
        }
    }

    /** Postgres was made anew, and the phones' volume wasn't. */
    @Test
    void peopleNobodyKnowsAnyMoreAreIntroducedAgain() {
        new App(api, folder).seeded().close();
        api.forgetEverything();
        try (var app = new App(api, folder).seeded()) {
            assertEverythingIsThere();
        }
    }

    /** The same, in the middle of the history: what was saved before is gone too. */
    @Test
    void aDatabaseThatIsReplacedWhileSeedingGoesOnGetsEverything() {
        var replaced = new AtomicBoolean();
        api.instead = request -> {
            if (api.saved.size() == 5 && replaced.compareAndSet(false, true)) {
                api.forgetEverything();
            }
            return null;
        };
        try (var app = new App(api, folder).seeded()) {
            assertThat(replaced).isTrue();
            assertEverythingIsThere();
        }
    }

    private void assertEverythingIsThere() {
        var people = new TreeMap<String, String>();
        api.athletes.forEach((id, body) -> people.put(id, body.get("name").asString() + " " + body.get("country").asString()));
        assertThat(people).isEqualTo(Map.of("ada", "Ada GB", "ben", "Ben GB", "cleo", "Cleo KE", "dunja", "Dunja GB", "emil", "Emil NO",
                "farah", "Farah ZA", "goran", "Goran NO", "hana", "Hana ZA"));
        assertThat(api.yeses.keySet()).containsExactlyInAnyOrderElementsOf(
                People.YESES.stream().map(yes -> yes.from() + " " + yes.about()).toList());

        var expected = new TreeSet<String>();
        var today = LocalDate.now(ZoneOffset.UTC);
        People.ALL.forEach(person -> today.minusDays(10).datesUntil(today)
                .forEach(day -> History.of(person, day).ifPresent(activity -> expected.add(activity.id().toString()))));
        assertThat(expected).hasSizeGreaterThan(20);
        assertThat(api.saved.keySet()).isEqualTo(expected);
        api.saved.values().forEach(saved -> assertThat(saved.at()).hasSize(saved.complete().get("points").asInt()));
    }
}
