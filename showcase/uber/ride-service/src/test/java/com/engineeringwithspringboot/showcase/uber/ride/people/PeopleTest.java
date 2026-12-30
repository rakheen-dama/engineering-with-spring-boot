package com.engineeringwithspringboot.showcase.uber.ride.people;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.ride.support.Contract;
import com.engineeringwithspringboot.showcase.uber.ride.support.RideTest;
import org.junit.jupiter.api.Test;

class PeopleTest extends RideTest {

    @Test
    void introducedChangedAndSaidAgain() {
        isProblem(api.get("newcomer", "/api/me"), 401, "person-unknown");
        for (var name : new String[] {" Ada ", "Ada", "Ada L."}) {
            var said = api.put("newcomer", "/api/me", "{\"name\": \"" + name + "\"}").ok();
            Contract.fits("put", "/api/me", said);
            assertThat(said.text("name")).isEqualTo(name.strip());
        }
        assertThat(api.get("newcomer", "/api/me").ok().body().toString()).isEqualTo("{\"id\":\"newcomer\",\"name\":\"Ada L.\",\"driver\":null}");

        api.put("dee-too", "/api/me", "{\"name\": \"Dee\", \"car\": \"Red Kia Rio\", \"plate\": \"KRB 388\"}").ok();
        api.put("dee-too", "/api/me", "{\"name\": \"Dee\", \"car\": \"White VW Polo\", \"plate\": \"KRB 217\"}").ok();
        assertThat(api.get("dee-too", "/api/me").body().required("driver").toString()).isEqualTo("{\"car\":\"White VW Polo\",\"plate\":\"KRB 217\"}");
    }

    @Test
    void ridersStayRidersAndDriversDrivers() {
        var ada = rider();
        var dee = driver();
        isInvalid(api.put(ada, "/api/me", "{\"name\": \"Ada\", \"car\": \"Red Kia Rio\", \"plate\": \"KRB 1\"}"), "car");
        isInvalid(api.put(dee, "/api/me", "{\"name\": \"Dee\", \"car\": null, \"plate\": null}"), "car");
        assertThat(api.get(ada, "/api/me").body().required("driver").isNull()).isTrue();
        assertThat(api.get(dee, "/api/me").body().required("driver").isNull()).isFalse();
    }

    @Test
    void whatIsRefused() {
        isInvalid(api.put("strange", "/api/me", "{}"), "name");
        isInvalid(api.put("strange", "/api/me", "{\"name\": \"  \"}"), "name");
        isInvalid(api.put("strange", "/api/me", "{\"name\": 5}"), "name");
        isInvalid(api.put("strange", "/api/me", "{\"name\": \"" + "x".repeat(41) + "\"}"), "name");
        isInvalid(api.put("strange", "/api/me", "{\"name\": \"a\\u0000b\"}"), "name");
        isInvalid(api.put("strange", "/api/me", "{\"name\": \"a\\ud800b\"}"), "name");
        isInvalid(api.put("strange", "/api/me", "{\"name\": \"Dee\", \"car\": \"Kia\"}"), "plate");
        isInvalid(api.put("strange", "/api/me", "{\"name\": \"Dee\", \"plate\": \"KRB\"}"), "car");
        isInvalid(api.put("strange", "/api/me", "{\"name\": \"Dee\", \"car\": \"Kia\", \"plate\": \"1234567890123\"}"), "plate");
        isInvalid(api.put("strange", "/api/me", "{\"name\": \"Dee\", \"admin\": true}"), "admin");
        assertThat(count("SELECT count(*) FROM people WHERE id = 'strange'")).isZero();
    }

    /** Gap 12: who it is comes from the gateway, and each of the two has their own routes. */
    @Test
    void everybodyOnTheirOwnRoutes() {
        var ada = rider();
        var dee = driver();
        isProblem(api.post(dee, "/api/fares", TRIP), 403, "riders-only");
        isProblem(api.post(dee, "/api/rides", "{}"), 403, "riders-only");
        isProblem(api.get(dee, "/api/rides/current"), 403, "riders-only");
        isProblem(api.get(ada, "/api/driver"), 403, "drivers-only");
        isProblem(api.post(ada, "/api/driver/back", null), 403, "drivers-only");
        isProblem(answer(ada, java.util.UUID.randomUUID(), "ACCEPT"), 403, "drivers-only");
        isProblem(api.post("nobody-knows", "/api/fares", "not even json"), 401, "person-unknown");
        isProblem(api.get("nobody-knows", "/api/dispatch/rides"), 401, "person-unknown");
        isInvalid(api.get(null, "/api/me"), "X-User-Id");
        isInvalid(api.get("Not An Id", "/api/me"), "X-User-Id");
    }
}
