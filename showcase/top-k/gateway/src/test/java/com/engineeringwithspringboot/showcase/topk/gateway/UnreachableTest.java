package com.engineeringwithspringboot.showcase.topk.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** One service has no process behind its address, the other not even an address: 502 for each, and the others go on. */
@TestPropertySource(properties = {
        "gateway.services.top-titles.url=http://127.0.0.1:9", "gateway.services.top-titles.health-url=http://127.0.0.1:9",
        "gateway.services.loan-ingest.url=http://loan-ingest.invalid:31101",
        "gateway.services.loan-ingest.health-url=http://loan-ingest.invalid:31151"})
class UnreachableTest extends EdgeTest {

    @Test
    void eachIsNamedAndNothingAboutWhereItIs() {
        for (var path : new String[] {BOARD, "/api/docs/top-titles", "/api/docs/loan-ingest"}) {
            var response = get(path);

            assertRefused(response, 502, "upstream-unavailable");
            assertThat(response.body()).contains("\"service\":\"" + (path.endsWith("loan-ingest") ? "loan-ingest" : "top-titles") + "\"")
                    .doesNotContain("127.0.0.1", ".invalid");
        }
    }

    @Test
    void theGatewayItselfAnswersAndSoDoTheOthers() {
        assertThat(get(DEMO).statusCode()).isEqualTo(200);
        assertThat(get("/").statusCode()).isEqualTo(200);
        assertThat(get("/api/meta").statusCode()).isEqualTo(200);
        var health = get("/api/system/health");
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(health.body()).contains("\"status\":\"DEGRADED\"", "\"gateway\":\"UP\"", "\"loan-ingest\":\"DOWN\"",
                "\"top-titles\":\"DOWN\"");
    }
}
