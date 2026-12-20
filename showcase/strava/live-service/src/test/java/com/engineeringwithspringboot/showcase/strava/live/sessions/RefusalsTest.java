package com.engineeringwithspringboot.showcase.strava.live.sessions;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.strava.live.support.Api;
import com.engineeringwithspringboot.showcase.strava.live.support.Contract;
import com.engineeringwithspringboot.showcase.strava.live.support.LiveTest;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** What isn't taken, with the codes and texts of the contracts, and never with what was sent. */
class RefusalsTest extends LiveTest {

    private static final String GOOD = update(UUID.fromString("01a23067-3580-7000-8000-000000000000"), "RECORDING", 16, 0, 2);
    private final String ada = somebody("ada");

    @BeforeEach
    void whole() {
        awaitCopied();
    }

    @Test
    void theExampleOfTheContractIsTaken() {
        assertThat(share(ada, Contract.example("live-update")).status()).isEqualTo(204);
        assertThat(share(ada, GOOD.replace("60.0,", "60,")).status()).as("a whole number is a number").isEqualTo(204);
        assertThat(share(ada, GOOD.replace("\"seq\":[0, 1]", "\"seq\":[0, 49999]")).status()).as("the last point of the longest").isEqualTo(204);
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
            "state":"RECORDING"          ; "state":"FLYING"                     ; state
            "state":"RECORDING"          ; "state":1                            ; state
            "type":"RIDE",               ; ``                                   ; type
            "type":"RIDE"                ; "type":"SWIM"                        ; type
            "distanceMeters":16          ; "distanceMeters":-1                  ; distanceMeters
            "distanceMeters":16          ; "distanceMeters":1.5                 ; distanceMeters
            "distanceMeters":16          ; "distanceMeters":"16"                ; distanceMeters
            "distanceMeters":16          ; "distanceMeters":99999999999         ; distanceMeters
            "movingSeconds":2            ; "movingSeconds":null                 ; movingSeconds
            "movingSeconds":2            ; "movingSeconds":2,"speed":8          ; speed
            -7000-                       ; -4000-                               ; activityId
            01a23067-3580-7000-8000-000000000000 ; x                            ; activityId
            "seq":[0, 1]                 ; "seq":[0, -1]                        ; points.seq[1]
            "seq":[0, 1]                 ; "seq":[0, 50000]                     ; points.seq[1]
            "seq":[0, 1]                 ; "seq":[0]                            ; points
            "seq":[0, 1],                ; ``                                   ; points.seq
            "lat":[60.0, 60.0001]        ; "lat":[60.0, 90.5]                   ; points.lat[1]
            "lat":[60.0, 60.0001]        ; "lat":[60.0, null]                   ; points.lat[1]
            "lat":[60.0, 60.0001]        ; "lat":[60.0, "60"]                   ; points.lat[1]
            "lon":[10.5, 10.5]           ; "lon":[-181, 10.5]                   ; points.lon[0]
            """)
    void whatIsNotRightIsNamed(String right, String wrong, String field) {
        var body = GOOD.replace(right, wrong);
        assertThat(body).isNotEqualTo(GOOD);
        var reply = share(ada, body);
        isProblem(reply, 400, "invalid-request");
        Contract.fits("post", "/api/athletes/{athleteId}/live", reply);
        assertThat(reply.text("detail")).isEqualTo("Something in the request is not right.");
        assertThat(reply.body().required("errors").get(0).required("field").asString()).isEqualTo(field);
        isProblem(poll(ada, ada, null), 404, "not-live");
    }

    @Test
    void moreThanAHundredPointsOrAnActivityFromTheFuture() {
        isProblem(share(ada, update(newActivity(), "RECORDING", 16, 0, 101)), 400, "invalid-request");
        assertThat(share(ada, update(newActivity(), "RECORDING", 16, 0, 100)).status()).isEqualTo(204);
        var future = Instant.now().plus(Duration.ofMinutes(11));
        isProblem(share(ada, update(activityAt(future), "RECORDING", 16, 0, 1)), 400, "invalid-request");
        assertThat(share(ada, update(activityAt(future.minusSeconds(120)), "RECORDING", 16, 0, 1)).status()).isEqualTo(204);
    }

    /** Before anything else is looked at: the body isn't even JSON. */
    @Test
    void nobodyMovesForSomebodyElse() {
        isProblem(api.post("ben", "/api/athletes/" + ada + "/live", "nonsense"), 403, "not-yours");
        isProblem(api.post("ben", "/api/athletes/" + ada + "/live", GOOD), 403, "not-yours");
        isProblem(poll(ada, ada, null), 404, "not-live");
    }

    @Test
    void whoIsAskingIsAlwaysSaid() {
        isProblem(api.get(null, "/api/live"), 400, "invalid-request");
        isProblem(api.get("a|b", "/api/live"), 400, "invalid-request");
        isProblem(api.send("GET", null, ada, "/api/live", null), 401, "caller-unknown");
        isProblem(api.send("GET", "somebody-elses-token", ada, "/api/live", null), 401, "caller-unknown");
        isProblem(api.get(ada, "/actuator/health"), 403, "caller-not-allowed");
        isProblem(api.get(ada, "/internal/live"), 403, "caller-not-allowed");
    }

    @Test
    void addressesAndCursors() {
        isProblem(api.get(ada, "/api/athletes/ADA/live"), 400, "invalid-request");
        isProblem(api.get(ada, "/api/athletes/" + ada + "/live?since=-1"), 400, "invalid-request");
        isProblem(api.get(ada, "/api/athletes/" + ada + "/live?since=9007199254740992"), 400, "invalid-request");
        isProblem(api.get(ada, "/api/athletes/" + ada + "/live?since=x"), 400, "invalid-request");
        isProblem(api.get(ada, "/api/athletes/" + ada + "/live?activity=x"), 400, "invalid-request");
        isProblem(api.get(ada, "/api/nothing"), 404, "not-found");
        isProblem(api.get(ada, "/api//live"), 400, "path-not-plain");
        isProblem(api.get(ada, "/api/%6Cive"), 400, "path-not-plain");
        isProblem(api.send("DELETE", GATEWAY, ada, "/api/live", null), 405, "method-not-allowed");
        isProblem(share(ada, "{"), 400, "invalid-request");
        isProblem(share(ada, " ".repeat(64 * 1024) + GOOD), 413, "body-too-large");
        assertThat(api.get(ada, "/api/athletes/Zed-was-here/live").body().toString()).doesNotContain("Zed");
    }

    /** The actuator has a port of its own, and needs no token. */
    @Test
    void health() {
        awaitCopied();
        assertThat(new Api(managementPort).send("GET", null, null, "/actuator/health/readiness", null).text("status")).isEqualTo("UP");
    }
}
