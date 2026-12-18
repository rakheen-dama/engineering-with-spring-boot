package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.Socket;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Written to a raw socket, so no client tidies the path first. Nothing odd is forwarded, with either login. */
class OddPathsTest extends EdgeTest {

    private static final String PLAIN = "/v1/payment-intents/pi_a";

    @ParameterizedTest
    @ValueSource(strings = {
            "/v1/payment-intents/..;/..;/internal/signing-keys/pk_a",
            "/v1/payment-intents/../../internal/signing-keys/pk_a",
            "/v1/payment-intents/%2e%2e/balance",
            "/v1/payment-intents/%2E%2E;/balance",
            "/v1/./balance",
            "/v1/balance;jsessionid=1",
            "/v1;x/balance",
            "/v1//balance",
            "//v1/balance",
            "/v1/balance/",
            "/v1/%62alance",
            "/%761/balance",
            "/v%31/balance",
            "/v1/elements/%63ard.html",
            "/v1/elements//card.html",
            "/v1/elements/..;/balance"})
    void underV1(String path) throws IOException {
        var response = get(path, Signed.get(path), "");

        if (path.equals("/v1/balance/")) {                       // plain, signed, and nobody's
            assertThat(response).startsWith("HTTP/1.1 404");
        } else {
            assertThat(response).startsWith("HTTP/1.1 400").contains("\"code\":\"path-not-plain\"");
        }
        assertThat(SERVICES.received).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/payments/..;/..;/internal/signing-keys/pk_a",
            "/api/payments/../operator/ledger",
            "/api/payments/%2e%2e/operator/ledger",
            "/api/payments/%2E%2E;/operator/ledger",
            "/api/./operator/ledger",
            "/api;x=1/operator/ledger",
            "/api//operator/ledger",
            "//api/payments",
            "/%61pi/payments"})
    void underApi(String path) throws IOException {
        var demo = Browser.signedIn(port, "demo");
        var response = get(path, null, "Cookie: " + Browser.SESSION + "=" + demo.cookies.get(Browser.SESSION) + "\r\n");

        assertThat(response).startsWith("HTTP/1.1 400").contains("\"code\":\"path-not-plain\"")
                .containsIgnoringCase("X-Trace-Id: ").containsIgnoringCase("Content-Type: application/problem+json");
        assertThat(SERVICES.received).isEmpty();
    }

    /** Encoded letters read the same to the role rules and the routes, so they are allowed, and change nothing. */
    @Test
    void anEncodedLetterDoesNotHideAnOperatorsPath() throws IOException {
        var demo = Browser.signedIn(port, "demo");
        var cookie = "Cookie: " + Browser.SESSION + "=" + demo.cookies.get(Browser.SESSION) + "\r\n";

        assertThat(get("/api/%6Fperator/ledger", null, cookie)).startsWith("HTTP/1.1 403");
        assertThat(get("/api/o%70erator/merchants", null, cookie)).startsWith("HTTP/1.1 403");
        assertThat(SERVICES.received).isEmpty();
        assertThat(get("/api/%70ayments", null, cookie)).startsWith("HTTP/1.1 200");
        assertThat(SERVICES.onlyOne().headers().getFirst("X-Merchant-Id")).isEqualTo("m_demo");
        assertThat(SERVICES.onlyOne().service()).isEqualTo("payment-service");
    }

    /** A merchant's mistake. Addresses end up in logs and traces, so the request goes no further than here. */
    @ParameterizedTest
    @ValueSource(strings = {"/v1/payment-intents/4242424242424242", "/v1/payment-intents/4242-4242-4242-4242",
            "/v1/payment-intents/424242424242/history", "/v1/balance?card=4242424242424242"})
    void aCardNumberInTheAddress(String path) throws IOException {
        var response = get(path, Signed.get(path), "");

        assertThat(response).startsWith("HTTP/1.1 400").contains("\"code\":\"invalid-request\"").doesNotContain("4242");
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void aPlainSignedPathIsForwarded() throws IOException {
        assertThat(get(PLAIN, Signed.get(PLAIN), "")).startsWith("HTTP/1.1 200");
        assertThat(SERVICES.onlyOne().target()).isEqualTo(PLAIN);
    }

    private String get(String rawPath, Signed signed, String headers) throws IOException {
        if (signed != null) {
            headers += "X-Api-Key: " + signed.publishableKey() + "\r\nX-Timestamp: " + signed.timestamp() + "\r\nX-Nonce: "
                    + signed.nonce() + "\r\nX-Signature: " + signed.signature() + "\r\n";
        }
        try (var socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(("GET " + rawPath + " HTTP/1.1\r\nHost: localhost\r\n" + headers
                    + "Connection: close\r\n\r\n").getBytes(UTF_8));
            return new String(socket.getInputStream().readAllBytes(), UTF_8);
        }
    }
}
