package com.engineeringwithspringboot.showcase.topk.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpRequest;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * A service that doesn't take our caller token says so with 401 or 403. A desk would read that as said to it, and give its loans
 * up for good (contracts/README.md, "Error codes").
 */
@ExtendWith(OutputCaptureExtension.class)
class OurTokenTest extends EdgeTest {

    @ParameterizedTest
    @CsvSource({"loan-ingest, POST, /v1/loans, 401, caller-unknown", "loan-ingest, POST, /v1/loans, 403, caller-not-allowed",
            "top-titles, GET, /v1/board/ever, 401, caller-unknown", "desks, PUT, /api/demo/line, 403, caller-not-allowed",
            "loan-ingest, GET, /api/docs/loan-ingest, 401, caller-unknown", "loan-ingest, POST, /v1/loans, 401, something-else"})
    void thatIsNotTakenIsOurFaultAndNotTheClients(String service, String method, String path, int status, String code, CapturedOutput log) {
        assertThat(send(good(service)).statusCode()).as("whatever the test before left").isEqualTo(200);
        SERVICES.answer(service, exchange -> Services.answer(exchange, status, "application/problem+json", "{\"code\":\"" + code + "\",\"detail\":\"theirs\"}"));

        for (int i = 0; i < 3; i++) {
            var answer = send(request(method, path));
            assertRefused(answer, 502, "upstream-unavailable");
            assertThat(answer.body()).contains("\"service\":\"" + service + "\"").doesNotContain("caller", "theirs");
        }

        assertThat(log.getAll().lines().filter(line -> line.contains("WARN") && line.contains(service))).as("once").singleElement().asString()
                .contains("our caller token", String.valueOf(status)).doesNotContain("token-of-");
        SERVICES.reset();
        assertThat(send(good(service)).statusCode()).isEqualTo(200);
        assertThat(log.getAll()).contains(service + " is back");
    }

    private HttpRequest.Builder good(String service) {
        return switch (service) {
            case Services.INGEST -> request("POST", LOANS);
            case Services.TITLES -> request("GET", BOARD);
            default -> request("GET", DEMO);
        };
    }

    /** Nor one that isn't even a problem: a desk may only give up for what loan-ingest says about its pass. */
    @ParameterizedTest
    @CsvSource({"401, text/html, <p>no", "403, application/json, ''", "401, application/json, [1]"})
    void norWhatNobodyCanRead(int status, String type, String body) {
        SERVICES.answer(Services.INGEST, exchange -> Services.answer(exchange, status, type, body));

        assertRefused(send(request("POST", LOANS)), 502, "upstream-unavailable");
    }

    /** These two are about the desk. */
    @ParameterizedTest
    @CsvSource({"401, pass-invalid", "403, desk-blocked"})
    void whatIsSaidToTheDeskPassesThrough(int status, String code) {
        var body = "{\"status\":" + status + ",\"code\":\"" + code + "\",\"detail\":\"" + "x".repeat(20_000) + "\"}";
        SERVICES.answer(Services.INGEST, exchange -> {
            exchange.getResponseHeaders().add("WWW-Authenticate", "Bearer");
            Services.answer(exchange, status, "application/problem+json", body);
        });

        var answer = send(request("POST", LOANS));

        assertThat(answer.statusCode()).isEqualTo(status);
        assertThat(answer.body()).isEqualTo(body);
        assertThat(answer.headers().allValues("WWW-Authenticate")).containsExactly("Bearer");
        assertThat(answer.headers().allValues("Content-Type")).containsExactly("application/problem+json");
    }
}
