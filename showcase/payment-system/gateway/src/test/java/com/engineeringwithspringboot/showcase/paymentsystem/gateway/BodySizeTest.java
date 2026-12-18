package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import org.junit.jupiter.api.Test;

/** 64 KB, whether the request says its length or not, signed or not; a signature covers a chunked body too. */
class BodySizeTest extends EdgeTest {

    private static final int LIMIT = 64 * 1024;

    @Test
    void aSignedBodyOverTheLimitThatArrivesInChunksIs413() {
        assertRefused(send(chunked(signed("x".repeat(LIMIT + 1)))), 413, "body-too-large");
        assertRefused(send(chunked(signed("x".repeat(5 * LIMIT)))), 413, "body-too-large");
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void theLimitIsCheckedBeforeTheSignature() {
        assertRefused(send(signed("x".repeat(LIMIT + 1)).withNonce("short")), 413, "body-too-large");
        assertRefused(send(signed("x".repeat(LIMIT + 1))), 413, "body-too-large");
    }

    @Test
    void aSignedBodyOfExactlyTheLimitPassesInChunksOrWhole() {
        var body = "x".repeat(LIMIT);

        assertThat(send(chunked(signed(body))).statusCode()).isEqualTo(200);
        assertThat(SERVICES.onlyOne().body()).isEqualTo(body);
        assertThat(send(signed(body)).statusCode()).isEqualTo(200);
    }

    @Test
    void aChunkedBodyThatWasAlteredDoesNotMatch() {
        assertRefused(send(chunked(signed("{\"amount\":1}").withBody("{\"amount\":2}"))), 401, "signature-mismatch");
    }

    /** A form's fields are the body, not parameters: they go through as they were signed. */
    @Test
    void aFormIsForwardedAsItsBytes() {
        var request = HttpRequest.newBuilder(signed("a=1&b=%7E&a=2").to(port).build(), (name, value) ->
                !name.equalsIgnoreCase("Content-Type")).header("Content-Type", "application/x-www-form-urlencoded");

        assertThat(send(request).statusCode()).isEqualTo(200);
        assertThat(SERVICES.onlyOne().target()).isEqualTo("/v1/payment-intents");
        assertThat(SERVICES.onlyOne().body()).isEqualTo("a=1&b=%7E&a=2");
    }

    @Test
    void theDashboardsApiHasTheSameLimit() {
        var demo = Browser.signedIn(port, "demo");
        var large = "x".repeat(LIMIT + 1);
        assertRefused(demo.send("POST", "/api/webhook-endpoints", large), 413, "body-too-large");
        var chunked = demo.request("POST", "/api/webhook-endpoints", null)
                .header("X-XSRF-TOKEN", demo.cookies.get("XSRF-TOKEN"))
                .POST(BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(large.getBytes(UTF_8))));
        assertRefused(demo.send(chunked), 413, "body-too-large");
        assertThat(SERVICES.received).isEmpty();
    }

    private static Signed signed(String body) {
        return Signed.request(Services.DEMO, "POST", "/v1/payment-intents", null, body);
    }

    private HttpRequest.Builder chunked(Signed request) {
        return request.to(port).method("POST",
                BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(request.body().getBytes(UTF_8))));
    }
}
