package com.engineeringwithspringboot.showcase.digitalwallet.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** contracts/README.md, "Who is calling": what a client says about itself counts for nothing but X-Acting-As. */
class WhoIsCallingTest extends EdgeTest {

    @ParameterizedTest
    @ValueSource(strings = {"/api/wallet", "/api/top-ups", "/api/notifications"})
    void aForgedIdentityIsDropped(String path) throws IOException {
        assertThat(raw("GET " + path, "X-Acting-As: " + ADA, "X-User-Id: " + BEN, "x-user-id: operator",
                "X-Caller-Token: forged", "x-caller-token: token-wallet-service", "Cookie: a=b", "Authorization: Bearer x",
                "Connection: X-User-Id, X-Caller-Token")).startsWith("HTTP/1.1 200");

        var forwarded = SERVICES.onlyOne();
        assertThat(forwarded.headers().get("X-User-Id")).containsExactly(ADA);
        assertThat(forwarded.headers().get("X-Caller-Token")).containsExactly("token-" + forwarded.service());
        for (var dropped : List.of("X-Acting-As", "Cookie", "Authorization")) {
            assertThat(forwarded.headers().get(dropped)).as(dropped).isNull();
        }
    }

    @Test
    void aForgedIdentityAloneIsNobody() throws IOException {
        assertThat(raw("GET /api/wallet", "X-User-Id: " + ADA, "X-Caller-Token: token-wallet-service"))
                .startsWith("HTTP/1.1 401").contains("\"code\":\"not-signed-in\"");
        assertThat(raw("GET /api/books/ledger", "X-User-Id: operator", "Authorization: Bearer x"))
                .startsWith("HTTP/1.1 401");
        assertThat(SERVICES.received).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/switcher/people", "/api/demo/crowd/runs", "/api/docs/wallet-service"})
    void onOpenPathsNobodyIsNamed(String path) {
        assertThat(send(request("GET", path, ADA).header("X-User-Id", BEN).header("X-Caller-Token", "forged"))
                .statusCode()).isEqualTo(200);

        var forwarded = SERVICES.onlyOne();
        assertThat(forwarded.headers().get("X-User-Id")).isNull();
        assertThat(forwarded.headers().get("X-Acting-As")).isNull();
        assertThat(forwarded.headers().get("X-Caller-Token")).containsExactly("token-" + forwarded.service());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "ada", "Operator", "operator ,usr_0123456789abcdefABCDEFgh", "usr_0123456789abcdefABCDEFg",
            "usr_0123456789abcdefABCDEFghi", "usr_0123456789abcdefABCDEF-h", "USR_0123456789abcdefABCDEFgh",
            "acc_0123456789abcdefABCDEFgh"})
    void whatIsNotAUserIdIsNobody(String who) throws IOException {
        for (var path : List.of("/api/wallet", "/api/books/ledger")) {
            assertThat(raw("GET " + path, "X-Acting-As: " + who)).startsWith("HTTP/1.1 401")
                    .contains("\"code\":\"not-signed-in\"").doesNotContain("0123456789");
        }
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void twoAtOnceAreNobody() throws IOException {
        for (var second : List.of(BEN, OPERATOR, ADA)) {
            assertThat(raw("GET /api/wallet", "X-Acting-As: " + ADA, "X-Acting-As: " + second)).startsWith("HTTP/1.1 401");
        }
        assertThat(SERVICES.received).isEmpty();
    }

    /** Two keys on one payment: whoever reads the other one than we do would send it twice. */
    @Test
    void oneIdempotencyKeyOnly() {
        var response = send(request("POST", "/api/transfers", ADA).header("Idempotency-Key", "one").header("Idempotency-Key", "two"));
        assertRefused(response, 400, "invalid-request");
        assertThat(response.body()).contains("Idempotency-Key").doesNotContain("\"one\"");
        assertThat(SERVICES.received).isEmpty();
    }
}
