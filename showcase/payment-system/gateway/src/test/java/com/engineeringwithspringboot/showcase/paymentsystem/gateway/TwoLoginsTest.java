package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Plan risk 2: signed requests and sessions side by side, and neither login opens the other's paths. */
class TwoLoginsTest extends EdgeTest {

    @Test
    void eachLoginOpensItsOwnPaths() {
        assertThat(send(Signed.get("/v1/balance")).body()).isEqualTo("{\"from\":\"reconciliation-service\"}");
        assertThat(SERVICES.onlyOne().target()).isEqualTo("/v1/balance");

        SERVICES.received.clear();
        var demo = Browser.signedIn(port, "demo");
        assertThat(demo.get("/api/balance").body()).isEqualTo("{\"from\":\"reconciliation-service\"}");
        assertThat(SERVICES.onlyOne().target()).isEqualTo("/dashboard/balance");
    }

    @Test
    void aSessionOpensNothingUnderV1() {
        var demo = Browser.signedIn(port, "demo");

        assertRefused(demo.get("/v1/balance"), 401, "signature-missing");
        assertRefused(demo.send("POST", "/v1/payment-intents", "{}"), 401, "signature-missing");
        assertRefused(demo.send("POST", "/v1/tokens", "{}"), 401, "key-unknown");
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void aSignatureOpensNothingUnderApi() {
        assertRefused(send(Signed.get("/api/balance")), 401, "not-signed-in");
        assertRefused(send(Signed.get("/api/operator/ledger")), 401, "not-signed-in");
        assertThat(SERVICES.received).isEmpty();
    }

    /** Each request carries both logins: the one that doesn't belong there neither helps nor gets through. */
    @Test
    void aCapturedSignedRequestAndAStolenSessionTogetherStillOpenOnlyTheirOwn() {
        var other = Browser.signedIn(port, "other");
        var captured = Signed.charge("k-1");

        assertRefused(other.send(captured.withTarget("/api/payments").to(port)), 403, "csrf");
        assertRefused(other.send(captured.withTarget("/v1/payment-intents").to(port)), 401, "signature-mismatch");
        assertThat(SERVICES.received).isEmpty();

        // a good signature with someone else's session: the signature's merchant, and no user
        assertThat(other.send(captured.to(port)).statusCode()).isEqualTo(200);
        var forwarded = SERVICES.onlyOne();
        assertThat(forwarded.headers().get("X-Merchant-Id")).containsExactly("m_demo");
        assertThat(forwarded.headers().get("X-User")).isNull();
    }
}
