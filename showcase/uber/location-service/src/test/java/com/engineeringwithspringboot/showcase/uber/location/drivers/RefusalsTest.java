package com.engineeringwithspringboot.showcase.uber.location.drivers;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.location.support.Contract;
import com.engineeringwithspringboot.showcase.uber.location.support.LocationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** What isn't taken: the field is named, never what was sent. */
class RefusalsTest extends LocationTest {

    private static final String GOOD = Contract.example("ping");

    @ParameterizedTest
    @CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
            "seq": 14            ; "seq": 0                  ; seq
            "seq": 14            ; "seq": 1.5                ; seq
            "seq": 14            ; "seq": "14"               ; seq
            "seq": 14            ; "seq": 9007199254740992   ; seq
            "seq": 14            ; "seq": null               ; seq
            "seq": 14            ; "seq": 14, "driverId": "eli" ; driverId
            "lat": -26.200504    ; "lat": -85.06             ; lat
            "lat": -26.200504    ; "lat": 1e999              ; lat
            "lat": -26.200504,   ; ``                        ; lat
            "lng": 28.448121     ; "lng": 180.1              ; lng
            "lng": 28.448121     ; "lng": "28"               ; lng
            0b6f7f0e-52a1        ; 0b6f7f0e                  ; session
            """)
    void aPing(String right, String wrong, String field) {
        var body = GOOD.replace(right, wrong);
        assertThat(body).isNotEqualTo(GOOD);
        var dee = somebody("dee");
        var reply = api.post(dee, "/api/driver/position", body);
        isProblem(reply, 400, "invalid-request");
        Contract.fits("post", "/api/driver/position", reply);
        assertThat(reply.body().at("/errors/0/field").asString()).isEqualTo(field);
        assertThat(position(dee).body().required("position").isNull()).isTrue();
    }

    @Test
    void theExampleIsTaken() {
        assertThat(api.post(somebody("dee"), "/api/driver/position", GOOD).status()).isEqualTo(204);
        assertThat(api.post(somebody("dee"), "/api/driver/position", GOOD.replace("28.448121", "28")).status()).as("a whole number is a number").isEqualTo(204);
    }

    @Test
    void whoIsAskingIsAlwaysSaid() {
        isProblem(api.post(null, "/api/driver/position", GOOD), 400, "invalid-request");
        isProblem(api.post("geo:x", "/api/driver/off-duty", "{\"session\":\"" + session() + "\"}"), 400, "invalid-request");
        isProblem(api.post(somebody("dee"), "/api/driver/off-duty", "{}"), 400, "invalid-request");
        isProblem(api.get("dee", "/api/driver/position"), 405, "method-not-allowed");
    }

    @ParameterizedTest
    @ValueSource(strings = {"lat=NaN&lng=1&radiusMetres=1&limit=1", "lat=Infinity&lng=1&radiusMetres=1&limit=1", "lat=86&lng=1&radiusMetres=1&limit=1",
            "lat=1&lng=-181&radiusMetres=1&limit=1", "lat=1&lng=1&radiusMetres=0&limit=1", "lat=1&lng=1&radiusMetres=50001&limit=1",
            "lat=1&lng=1&radiusMetres=1&limit=0", "lat=1&lng=1&radiusMetres=1&limit=1001", "lat=1&lng=1&radiusMetres=1", "lat=x&lng=1&radiusMetres=1&limit=1"})
    void aSearch(String query) {
        var reply = api.send("GET", MATCHING, null, "/internal/drivers/nearby?" + query, null);
        isProblem(reply, 400, "invalid-request");
        assertThat(reply.body().at("/errors/0/field").asString()).isNotBlank();
    }

    /** The corners of what is served: the largest circle at the edges of the map. */
    @ParameterizedTest
    @CsvSource({"85.05112878, 180", "-85.05112878, -180", "0, 180", "85, 0"})
    void theEdgesOfTheMap(double lat, double lng) {
        assertThat(api.send("GET", MATCHING, null, "/internal/drivers/nearby?radiusMetres=50000&limit=1000&lat=" + lat + "&lng=" + lng, null).status())
                .isEqualTo(200);
    }

    @Test
    void aDriversName() {
        isProblem(position("Dee"), 400, "invalid-request");
    }
}
