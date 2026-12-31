package com.engineeringwithspringboot.showcase.topk.toptitles.web;

import static com.engineeringwithspringboot.showcase.topk.toptitles.support.App.isProblem;
import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.toptitles.support.App;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Who gets in, before anything else is looked at (contracts/README.md, "Caller tokens"). */
class AtTheDoorTest {

    private static App app;

    @BeforeAll
    static void start() {
        app = new App();
    }

    @AfterAll
    static void stop() {
        app.close();
    }

    @Test
    void onlyWithAToken() {
        for (var path : List.of("/v1/board/today", "/v1/titles/a", "/v1/sheets", "/api/counting", "/v3/api-docs", "/anything", "/")) {
            isProblem(app.api.send("GET", null, path, null), 401, "caller-unknown");
            isProblem(app.api.send("GET", "not-a-token-of-anybody", path, null), 401, "caller-unknown");
        }
    }

    @Test
    void aPathWithoutARuleIsNobodys() {
        for (var path : List.of("/", "/v1", "/v1/loans", "/v1/boards/today", "/api", "/api/demo/desks", "/api/countings", "/actuator/health", "/v3/api-docs.yaml", "/swagger-ui.html",
                "/error")) {
            isProblem(app.api.get(path), 403, "caller-not-allowed");
        }
    }

    @Test
    void onlyPlainPaths() {
        isProblem(app.api.get("/v1/board/../loans"), 400, "path-not-plain");
        isProblem(app.api.get("/v1/board/;x=1/today"), 400, "path-not-plain");
        isProblem(app.api.get("/v1/board/%2e%2e/loans"), 400, "path-not-plain");
        isProblem(app.api.get("/v1//board/today"), 400, "path-not-plain");
        isProblem(app.api.get("/v1/titles/hw%3A1"), 400, "path-not-plain");
        isProblem(app.api.get("/v1/titles/a%2fb"), 400, "invalid-request");
    }

    @Test
    void limits() {
        isProblem(app.api.send("POST", App.TOKEN, "/v1/board/today", "x".repeat(16 * 1024 + 1)), 413, "body-too-large");
        isProblem(app.api.send("GET", App.TOKEN, "/v1/board/today", null, "X-Large", "x".repeat(9 * 1024)), 431, "headers-too-large");
    }

    @Test
    void theDocsAreThere() {
        assertThat(app.api.get("/v3/api-docs").status()).isEqualTo(200);
    }
}
