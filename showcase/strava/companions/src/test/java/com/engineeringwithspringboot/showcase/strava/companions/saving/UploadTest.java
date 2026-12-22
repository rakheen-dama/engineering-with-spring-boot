package com.engineeringwithspringboot.showcase.strava.companions.saving;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.strava.companions.CompanionsProperties;
import com.engineeringwithspringboot.showcase.strava.companions.people.Course;
import com.engineeringwithspringboot.showcase.strava.companions.recording.ActivityIds;
import com.engineeringwithspringboot.showcase.strava.companions.recording.Point;
import com.engineeringwithspringboot.showcase.strava.companions.recording.Recording;
import com.engineeringwithspringboot.showcase.strava.companions.recording.StateChange.State;
import com.engineeringwithspringboot.showcase.strava.companions.recording.Type;
import com.engineeringwithspringboot.showcase.strava.companions.saving.Upload.Result;
import com.engineeringwithspringboot.showcase.strava.companions.support.PublicApi;
import com.engineeringwithspringboot.showcase.strava.companions.support.PublicApi.Reply;
import com.engineeringwithspringboot.showcase.strava.companions.support.PublicApi.Request;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** Saving against a server that loses answers, forgets points, refuses, or isn't Fellmark at all. */
class UploadTest {

    private static final Instant START = Instant.parse("2026-12-01T07:00:00Z");
    private static final String POINTS = ".*/points/.*";
    private static final String COMPLETE = ".*/activities/[^/]*";

    private final PublicApi api = new PublicApi();
    private final Fellmark fellmark = new Fellmark(RestClient.builder(), JsonMapper.shared(), new CompanionsProperties(api.uri(), Path.of("."),
            Duration.ofSeconds(8), 1000, Duration.ofSeconds(1), 4, Duration.ofMillis(2), Duration.ofSeconds(5), Duration.ofSeconds(1),
            Duration.ofSeconds(5), 10));
    private final Recording ride = new Recording(ActivityIds.newAt(START.toEpochMilli()), "ada", Type.RIDE, false, START);
    private final List<Point> way = new Course("GB", Type.RIDE, 1).points(START, Duration.ofSeconds(4_998));       // 2,500 points

    @BeforeEach
    void aRide() {
        api.athletes.put("ada", JsonMapper.shared().createObjectNode());
        way.forEach(ride::take);
        ride.press(State.COMPLETE, START.plusSeconds(5_000));
    }

    @AfterEach
    void close() {
        api.close();
    }

    @Test
    void pointsInChunksThenThatWasAllOfIt() {
        assertThat(upload().go()).isEqualTo(Result.SAVED);

        assertThat(api.requests).extracting(Request::path).extracting(path -> path.replaceAll(".*activities/[^/]*", ""))
                .containsExactly("/points/0", "/points/1000", "/points/2000", "");
        assertSavedWhole();
        assertThat(api.requests.getLast().body()).isEqualTo(JsonMapper.shared().readTree("""
                {"type":"RIDE","points":2500,"states":[{"state":"STARTED","at":"2026-12-01T07:00:00Z"},{"state":"COMPLETE","at":"2026-12-01T08:23:20Z"}]}"""));
    }

    /** Every answer is lost once, after the server has done what it was asked. */
    @Test
    void lostAnswersChangeNothing() {
        Set<String> lost = ConcurrentHashMap.newKeySet();
        api.lose = request -> lost.add(request.path());

        assertThat(upload().go()).isEqualTo(Result.SAVED);

        assertThat(api.requests).hasSize(8);
        assertSavedWhole();
    }

    @Test
    void theServerMissesSomeAfterAll() {
        Set<String> swallowed = ConcurrentHashMap.newKeySet();
        api.instead = request -> request.path().endsWith("/points/1000") && swallowed.add("1000") ? new Reply(204, "") : null;

        assertThat(upload().go()).isEqualTo(Result.SAVED);

        assertSavedWhole();
        assertThat(api.requests("PUT", ".*/points/0")).as("not from the start").hasSize(1);
    }

    /** At most four rounds; and a position that makes no sense isn't followed. */
    @ParameterizedTest
    @CsvSource({"1000, 5", "2500, 1", "-1, 1", "999999, 1"})
    void aServerThatNeverHasEnoughIsLeftAloneForNow(int missingFrom, int completes) {
        api.instead = request -> request.is("PUT", COMPLETE)
                ? new Reply(409, "{\"code\":\"points-missing\",\"missingFrom\":" + missingFrom + "}") : null;

        assertThat(upload().go()).isEqualTo(Result.LATER);

        assertThat(api.requests("PUT", COMPLETE)).hasSize(completes);
    }

    /** It stops after four tries, and goes on later from the first point that isn't known to be there. */
    @Test
    void aServerThatIsAwayIsAskedAgainLater() {
        api.instead = request -> request.path().endsWith("/points/2000") ? Reply.NONE : null;
        var upload = upload();
        assertThat(upload.go()).isEqualTo(Result.LATER);
        assertThat(api.requests("PUT", ".*/points/2000")).hasSize(4);

        api.instead = request -> null;
        assertThat(upload.go()).isEqualTo(Result.SAVED);
        assertThat(api.requests("PUT", ".*/points/0")).hasSize(1);
        assertSavedWhole();
    }

    @ParameterizedTest
    @CsvSource({"400, invalid-request", "403, not-yours", "404, not-found", "411, length-required", "413, body-too-large",
            "422, anything", "409, something-else"})
    void aRefusalIsNotRepeated(int status, String code) {
        for (var path : List.of(POINTS, COMPLETE)) {
            api.requests.clear();
            api.instead = request -> request.is("PUT", path) ? Reply.problem(status, code) : null;
            var upload = upload();
            assertThat(upload.go()).isEqualTo(Result.REFUSED);
            assertThat(upload.refusal()).isEqualTo(code);
            assertThat(api.requests("PUT", path)).hasSize(1);
        }
    }

    @ParameterizedTest
    @CsvSource({"401, person-unknown", "408, ''", "429, ''", "500, unexpected", "502, upstream-unavailable", "503, busy", "504, upstream-timeout"})
    void whatPassesIsTriedFourTimes(int status, String code) {
        api.instead = request -> Reply.problem(status, code);
        assertThat(upload().go()).isEqualTo(Result.LATER);
        assertThat(api.requests).hasSize(4);
    }

    /** Somebody between the phone and Fellmark: it passes, and the ride must not be refused for good by a stranger. */
    @Test
    void a4xxWithoutACodeIsNotFellmarks() {
        for (var body : List.of("", "<html>Sign in first</html>", "{\"error\":\"forbidden\"}", "{\"code\":null}")) {
            for (int status : new int[] {403, 404, 413, 422}) {
                api.instead = request -> new Reply(status, body);
                assertThat(upload().go()).as("%s %s", status, body).isEqualTo(Result.LATER);
            }
        }
        api.instead = request -> null;
        assertThat(upload().go()).isEqualTo(Result.SAVED);
    }

    /** A hotel's sign-in page, or another activity: no reason to forget the only copy there is. */
    @Test
    void a200ThatIsNotAboutThisActivityIsNotSaved() {
        for (var body : List.of("<html>Welcome</html>", "{}", "[]", "", "{\"activityId\":\"01a23067-3580-7000-8000-00000000a0da\"}")) {
            api.instead = request -> new Reply(200, body);
            assertThat(upload().go()).as(body).isEqualTo(Result.LATER);
        }
    }

    @Test
    void deletedSinceIsSavedToo() {
        api.instead = request -> request.is("PUT", COMPLETE) ? new Reply(200, "{\"activityId\":\"" + ride.id() + "\",\"state\":\"DELETED\"}") : null;
        assertThat(upload().go()).isEqualTo(Result.SAVED);
    }

    @Test
    void askingFirstSavesTheRequests() {
        assertThat(Upload.askingFirst(fellmark, ride, 1000).go()).isEqualTo(Result.SAVED);
        assertThat(api.requests).hasSize(5);
        api.requests.clear();

        assertThat(Upload.askingFirst(fellmark, ride, 1000).go()).isEqualTo(Result.SAVED);
        assertThat(api.requests).hasSize(1);
        assertSavedWhole();
    }

    private Upload upload() {
        return Upload.of(fellmark, ride, 1000);
    }

    private void assertSavedWhole() {
        assertThat(api.saved).hasSize(1);
        var saved = api.saved.get(ride.id().toString());
        assertThat(saved.at()).isEqualTo(way.stream().map(Point::at).toList());
        assertThat(saved.lat()).isEqualTo(way.stream().map(Point::lat).toList());
        assertThat(saved.lon()).isEqualTo(way.stream().map(Point::lon).toList());
    }
}
