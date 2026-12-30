package com.engineeringwithspringboot.showcase.uber.ride.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.ride.support.RideTest;
import org.junit.jupiter.api.Test;

/** Who gets in, before anything else is looked at (contracts/README.md, "Caller tokens"). */
class AtTheDoorTest extends RideTest {

    @Test
    void nobodyWithoutATokenAndNobodyWhereTheyDontBelong() {
        isProblem(api.send("GET", null, "ada", "/api/anything", null), 401, "caller-unknown");
        isProblem(api.send("GET", "not-a-token-of-anybody", "ada", "/api/anything", null), 401, "caller-unknown");
        isProblem(api.send("GET", MATCHING, "ada", "/api/anything", null), 403, "caller-not-allowed");
        isProblem(api.send("GET", GATEWAY, "ada", "/internal/anything", null), 403, "caller-not-allowed");
        isProblem(api.send("GET", GATEWAY, "ada", "/actuator/health", null), 403, "caller-not-allowed");
        isProblem(api.get("ada", "/api/anything"), 404, "not-found");
        isProblem(api.send("GET", MATCHING, null, "/internal/anything", null), 404, "not-found");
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
