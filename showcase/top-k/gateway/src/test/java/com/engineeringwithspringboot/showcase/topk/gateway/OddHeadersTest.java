package com.engineeringwithspringboot.showcase.topk.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;

/** Headers that nobody should send. */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = "gateway.environment=odd-headers")      // a Tomcat of its own: it logs such a thing once a day
class OddHeadersTest extends EdgeTest {

    private static final String SECRET = "desk-01.SECRETPASS";

    /**
     * Tomcat refuses these before any code of ours sees them, and by default writes the whole line into the log. Written as they
     * are: no client would send them.
     */
    @Test
    void aSecretThatCannotBeReadIsInNoLog(CapturedOutput log) throws IOException {
        for (var header : new String[] {"Authorization: Bearer " + SECRET + "\u0001", "Authorization : Bearer " + SECRET, "Authorization\u0001: " + SECRET,
                "X-Caller-Token: " + SECRET + "\u007f", "Authorization: Bearer " + SECRET + "\r\u0001"}) {
            assertThat(raw("POST /v1/loans", header, "Content-Length: 0")).startsWith("HTTP/1.1 400").contains("\"code\":\"invalid-request\"")
                    .doesNotContain("SECRET");
        }
        raw("POST /v1/loans", "Cookie: $Version=1; a=\"" + SECRET, "Content-Length: 0");

        assertThat(log.getAll()).contains("Started OddHeadersTest").doesNotContain("SECRET");
    }

    /** There is one form of each answer: the service is asked, the page comes, and a refusal has its code. */
    @ParameterizedTest
    @ValueSource(strings = {"text/html", "garbage", "application/xml", "text/html;q=x", "image/png", ""})
    void whatSomebodyWouldRatherHaveChangesNothing(String accept) {
        for (var path : new String[] {BOARD, "/api/meta", "/api/system/health", "/api/docs/gateway", "/api/docs/top-titles", "/", "/sheets"}) {
            assertThat(send(request("GET", path).header("Accept", accept)).statusCode()).as(path).isEqualTo(200);
        }
        assertThat(SERVICES.received).filteredOn(r -> r.target().equals(BOARD)).singleElement()
                .satisfies(r -> assertThat(r.headers().getFirst("Accept")).as("passed on as it came").isEqualTo(accept));
        assertRefused(send(request("GET", "/v1/none").header("Accept", accept)), 404, "not-found");
        assertRefused(send(request("GET", LOANS).header("Accept", accept)), 405, "method-not-allowed");
        assertRefused(send(request("GET", "/v1//x").header("Accept", accept)), 400, "path-not-plain");
    }
}
