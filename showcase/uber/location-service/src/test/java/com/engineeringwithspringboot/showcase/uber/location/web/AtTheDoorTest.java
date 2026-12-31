package com.engineeringwithspringboot.showcase.uber.location.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.location.support.LocationTest;
import org.junit.jupiter.api.Test;

/** Who gets in, before anything else is looked at (contracts/README.md, "Caller tokens"). */
class AtTheDoorTest extends LocationTest {

    @Test
    void nobodyWithoutATokenAndNobodyWhereTheyDontBelong() {
        isProblem(api.send("GET", null, "ada", "/api/anything", null), 401, "caller-unknown");
        isProblem(api.send("GET", "not-a-token-of-anybody", "ada", "/api/anything", null), 401, "caller-unknown");
        isProblem(api.send("GET", MATCHING, "ada", "/api/anything", null), 403, "caller-not-allowed");
        isProblem(api.send("GET", GATEWAY, "ada", "/internal/drivers/nearby", null), 403, "caller-not-allowed");
        isProblem(api.send("GET", GATEWAY, "ada", "/actuator/health", null), 403, "caller-not-allowed");
        isProblem(api.get("ada", "/api/anything"), 404, "not-found");
        isProblem(api.send("GET", MATCHING, null, "/internal/drivers/nearby", null), 400, "invalid-request");
    }

    /** Each of the two has its own path under the same address. */
    @Test
    void theTwoInsideStayApart() {
        assertThat(api.send("GET", RIDE, null, "/internal/drivers/dee/position", null).status()).isEqualTo(200);
        isProblem(api.send("GET", RIDE, null, "/internal/drivers/nearby", null), 403, "caller-not-allowed");
        isProblem(api.send("GET", RIDE, null, "/internal/drivers/dee", null), 403, "caller-not-allowed");
        isProblem(api.send("GET", MATCHING, null, "/internal/drivers/dee/position", null), 403, "caller-not-allowed");
    }

    @Test
    void onlyPlainPaths() {
        isProblem(api.get("ada", "/api/../internal/x"), 400, "path-not-plain");
        isProblem(api.get("ada", "/api/;x=1/internal"), 400, "path-not-plain");
        isProblem(api.get("ada", "/api/%2e%2e/internal"), 400, "path-not-plain");
        isProblem(api.get("ada", "/api/a%2fb"), 400, "invalid-request");
    }

    @Test
    void onlySmallBodies() {
        isProblem(api.post("ada", "/api/anything", "\"" + "x".repeat(16 * 1024) + "\""), 413, "body-too-large");
    }

    @Test
    void theDocsAreThere() {
        assertThat(api.get(null, "/v3/api-docs").status()).isEqualTo(200);
    }
}
