package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/** {@code /v1}: what a signature lets through, and what it doesn't (contracts/signing.md). */
class SignedRequestsTest extends EdgeTest {

    private static final String PAYMENT = "/v1/payment-intents/pi_0123456789abcdefABCDEFgh";

    @Test
    void aRequestReachesItsServiceAsItWasSigned() {
        var request = Signed.request(Services.DEMO, "POST", "/v1/payment-intents", "order-1001",
                "{\"amount\": 2499,\"currency\":\"usd\",\"description\":\"Café mug\"}");

        assertThat(send(request).statusCode()).isEqualTo(200);

        var forwarded = SERVICES.onlyOne();
        assertThat(forwarded.method()).isEqualTo("POST");
        assertThat(forwarded.target()).isEqualTo("/v1/payment-intents");
        assertThat(forwarded.body()).isEqualTo(request.body());
        assertThat(forwarded.headers().getFirst("Idempotency-Key")).isEqualTo("order-1001");
        assertThat(forwarded.headers().getFirst("Content-Type")).startsWith("application/json");
    }

    @Test
    void aQueryIsForwardedAsItWasSigned() {
        assertThat(send(Signed.get(PAYMENT + "?a=1%202&b=x&b=y")).statusCode()).isEqualTo(200);
        assertThat(SERVICES.onlyOne().target()).isEqualTo(PAYMENT + "?a=1%202&b=x&b=y");
    }

    @Test
    void aRequestAlteredAnywhereIsRefused() {
        var now = Instant.now().getEpochSecond();
        Map<String, UnaryOperator<Signed>> alterations = Map.of(
                "the body", r -> r.withBody("{\"paymentMethod\":\"tok_another00000000000000000\"}"),
                "no body", r -> r.withBody(""),
                "the path", r -> r.withTarget("/v1/payment-intents/pi_another00000000000000000/transactions"),
                "the query", r -> r.withTarget(r.target() + "?expand=all"),
                "the method", r -> r.withMethod("PUT"),
                "the time", r -> r.withTimestamp(String.valueOf(now + 60)),
                "the nonce", r -> r.withNonce("another-nonce-1"),
                "the Idempotency-Key", r -> r.withIdempotencyKey("another-key"),
                "no Idempotency-Key", r -> r.withIdempotencyKey(null));

        alterations.forEach((what, alter) -> {
            var response = send(alter.apply(Signed.charge("order-1001-attempt-1")));
            assertThat(response.body()).as(what).contains("\"code\":\"signature-mismatch\"");
            assertRefused(response, 401, "signature-mismatch");
        });
        assertRefused(send(Signed.charge(null).withIdempotencyKey("added")), 401, "signature-mismatch");
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void aSecondIdempotencyKeyIsRefusedRatherThanGuessedAt() {
        var twice = Signed.charge("order-1").to(port).header("Idempotency-Key", "order-2");

        assertRefused(send(twice), 401, "signature-missing");
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void aCapturedRequestWorksOnceOnly() {
        var captured = Signed.charge("order-1001-attempt-1");

        assertThat(send(captured).statusCode()).isEqualTo(200);
        assertRefused(send(captured), 401, "nonce-reused");
        assertThat(SERVICES.received).hasSize(1);
    }

    /** Kept as long as the request could still pass the time check: twice the window, for one signed a window ahead. */
    @Test
    void aNonceIsRememberedForTwiceTheWindow() {
        var request = Signed.get("/v1/balance");
        send(request);

        var kept = redis.getExpire("copperbell:nonce:" + request.publishableKey() + ":" + request.nonce());
        assertThat(kept).isBetween(595L, 601L);
    }

    @Test
    void theSameNonceFromAnotherMerchantIsAnotherNonce() {
        var mine = Signed.get("/v1/balance");
        var theirs = new Signed(mine.method(), mine.target(), Services.OTHER.publishableKey(), mine.timestamp(),
                mine.nonce(), null, "", Signed.sign(Services.OTHER.secretKey(), mine.timestamp(), mine.nonce(), "GET",
                        mine.target(), null, ""));

        assertThat(send(mine).statusCode()).isEqualTo(200);
        assertThat(send(theirs).statusCode()).isEqualTo(200);
        assertThat(SERVICES.received).extracting(r -> r.headers().getFirst("X-Merchant-Id"))
                .containsExactly("m_demo", "m_other");
    }

    @Test
    void aRefusedRequestUsesUpNoNonce() {
        var request = Signed.charge("order-1001-attempt-1");

        assertRefused(send(request.withBody("{}")), 401, "signature-mismatch");
        assertThat(send(request).statusCode()).isEqualTo(200);
    }

    @Test
    void aRequestSignedTooLongAgoOrTooFarAheadIsRefused() {
        var now = Instant.now().getEpochSecond();
        for (long at : new long[] {now - 310, now + 310, 0}) {
            var response = send(Signed.at(at, Services.DEMO, "GET", "/v1/balance", null, ""));
            assertRefused(response, 401, "timestamp-outside-window");
        }
        assertThat(SERVICES.received).isEmpty();

        for (long at : new long[] {now - 290, now + 290}) {
            assertThat(send(Signed.at(at, Services.DEMO, "GET", "/v1/balance", null, "")).statusCode()).isEqualTo(200);
        }
    }

    @Test
    void theFourHeadersMustBeThereOnceAndWellFormed() {
        var good = Signed.get("/v1/balance");
        for (var missing : List.of("X-Api-Key", "X-Timestamp", "X-Nonce", "X-Signature")) {
            assertRefused(send(without(good, missing)), 401, "signature-missing");
            assertRefused(send(good.to(port).header(missing, "pk_second")), 401, "signature-missing");
        }
        for (var malformed : List.of(good.withNonce("short"), good.withNonce("has a space"), good.withTimestamp("now"),
                good.withTimestamp("-1"), good.withTimestamp("99999999999999999999"))) {
            assertRefused(send(malformed), 401, "signature-missing");
        }
        assertThat(SERVICES.received).isEmpty();
    }

    private java.net.http.HttpRequest.Builder without(Signed request, String header) {
        return java.net.http.HttpRequest.newBuilder(request.to(port).build(), (name, value) ->
                !name.equalsIgnoreCase(header));
    }

    @Test
    void anUnknownKeyIsRefusedAndNotAskedForEachTime() {
        var nobody = new Services.Merchant("m_x", "pk_test_nobody_at_all", "secret");

        assertRefused(send(Signed.request(nobody, "GET", "/v1/balance", null, "")), 401, "key-unknown");
        assertRefused(send(Signed.request(nobody, "GET", "/v1/balance", null, "")), 401, "key-unknown");
        assertThat(SERVICES.keyLookups).containsExactly(nobody.publishableKey());
    }

    @Test
    void theCustomersBrowserGetsATokenWithThePublishableKeyAlone() {
        var card = new Browser(port);
        var request = card.request("POST", "/v1/tokens", "{\"encryptedCard\":{}}")
                .header("Authorization", "Bearer " + Services.DEMO.publishableKey());

        assertThat(send(request).body()).isEqualTo("{\"from\":\"card-vault\"}");
        var forwarded = SERVICES.onlyOne();
        assertThat(forwarded.headers().get("X-Merchant-Id")).containsExactly("m_demo");
        assertThat(forwarded.headers().get("Authorization")).isNull();

        for (var wrong : List.of("Bearer pk_test_nobody", "Bearer " + Services.DEMO.secretKey(), "Basic cGs6",
                Services.DEMO.publishableKey())) {
            assertRefused(send(card.request("POST", "/v1/tokens", "{}").header("Authorization", wrong)), 401,
                    "key-unknown");
        }
        assertRefused(send(card.request("POST", "/v1/tokens", "{}")), 401, "key-unknown");
        // and it opens nothing else
        assertRefused(send(card.request("GET", "/v1/balance", null)
                .header("Authorization", "Bearer " + Services.DEMO.publishableKey())), 401, "signature-missing");
    }

    @Test
    void aPathNobodyOwnsIs404OnlyOnceSigned() {
        for (var path : List.of("/v1/refunds", "/v1", "/v1/payment-intents/x/y/z", "/v1/internal/signing-keys/pk_a")) {
            assertRefused(send(new Browser(port).request("GET", path, null)), 401, "signature-missing");
            assertRefused(send(Signed.get(path)), 404, "not-found");
            assertRefused(send(Signed.request(Services.DEMO, "POST", path, null, "{}")), 404, "not-found");
        }
    }
}
