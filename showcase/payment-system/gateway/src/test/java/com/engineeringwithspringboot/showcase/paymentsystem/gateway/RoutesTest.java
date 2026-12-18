package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpRequest;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The ownership table of contracts/README.md: where each path goes, as what, and for whom. */
class RoutesTest extends EdgeTest {

    private static final List<String> FORGED = List.of("X-Merchant-Id", "X-User", "X-Caller-Token");

    private Browser demo;
    private Browser operator;

    @BeforeEach
    void signIn() {
        demo = Browser.signedIn(port, "demo");
        operator = Browser.signedIn(port, "operator");
    }

    @ParameterizedTest
    @CsvSource({
            "GET,  /v1/payment-intents/pi_a,                payment-service,        token-payments",
            "POST, /v1/payment-intents,                     payment-service,        token-payments",
            "POST, /v1/payment-intents/pi_a/transactions,   payment-service,        token-payments",
            "POST, /v1/payment-intents/pi_a/cancel,         payment-service,        token-payments",
            "GET,  /v1/payment-intents/pi_a/history,        reconciliation-service, token-reconciliation",
            "GET,  /v1/balance,                             reconciliation-service, token-reconciliation",
            "POST, /v1/webhook-endpoints,                   webhook-service,        token-webhooks",
            "DELETE, /v1/webhook-endpoints/we_a,            webhook-service,        token-webhooks"})
    void theSignedApi(String method, String path, String service, String token) {
        var request = forged(Signed.request(Services.OTHER, method, path, null, "").to(port));

        assertThat(send(request).statusCode()).isEqualTo(200);
        assertForwarded(service, path, token, "m_other", null);
    }

    @ParameterizedTest
    @CsvSource({
            "GET,  /api/payments?status=processing&limit=5, payment-service,        /dashboard/payments?status=processing&limit=5",
            "GET,  /api/payments/pi_a,                      payment-service,        /dashboard/payments/pi_a",
            "POST, /api/payments/pi_a/cancel,               payment-service,        /dashboard/payments/pi_a/cancel",
            "GET,  /api/developers,                         payment-service,        /dashboard/developers",
            "GET,  /api/change-stream,                      payment-service,        /dashboard/change-stream",
            "GET,  /api/payments/pi_a/history,              reconciliation-service, /dashboard/payments/pi_a/history",
            "GET,  /api/balance,                            reconciliation-service, /dashboard/balance",
            "GET,  /api/payments/pi_a/webhooks,             webhook-service,        /dashboard/payments/pi_a/webhooks",
            "POST, /api/webhook-endpoints,                  webhook-service,        /dashboard/webhook-endpoints",
            "DELETE, /api/webhook-endpoints/we_a,           webhook-service,        /dashboard/webhook-endpoints/we_a",
            "GET,  /api/webhook-deliveries/7,               webhook-service,        /dashboard/webhook-deliveries/7"})
    void aMerchantsDashboard(String method, String path, String service, String target) {
        assertThat(demo.send(forged(csrf(demo, method, path))).statusCode()).isEqualTo(200);
        assertForwarded(service, target, token(service), "m_demo", "demo");

        if (!path.equals("/api/change-stream")) {
            assertRefused(operator.send(csrf(operator, method, path)), 403, "wrong-role");
        }
        assertRefused(send(anonymous(method, path)), method.equals("GET") ? 401 : 403,
                method.equals("GET") ? "not-signed-in" : "csrf");
        assertThat(SERVICES.received).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({
            "POST, /api/operator/merchants,                 payment-service,        /operator/merchants,            operator",
            "GET,  /api/operator/inquiries?state=all,       reconciliation-service, /operator/inquiries?state=all,  operator",
            "POST, /api/operator/settlement-runs,           reconciliation-service, /operator/settlement-runs,      operator",
            "POST, /api/operator/discrepancies/4/review,    reconciliation-service, /operator/discrepancies/4/review, operator",
            "GET,  /api/operator/ledger,                    reconciliation-service, /operator/ledger,               operator",
            "GET,  /api/operator/ledger/open-items,         reconciliation-service, /operator/ledger/open-items,    operator",
            "GET,  /api/change-stream,                      payment-service,        /dashboard/change-stream,       operator",
            "GET,  /api/demo/network/authorizations,        card-network,           /demo/authorizations,           ",
            "PUT,  /api/demo/shop/webhook-mode,             demo-shop,              /demo/webhook-mode,             "})
    void theOperatorsPaths(String method, String path, String service, String target, String user) {
        assertThat(operator.send(forged(csrf(operator, method, path))).statusCode()).isEqualTo(200);
        assertForwarded(service, target, token(service), null, user);

        if (!path.equals("/api/change-stream")) {
            assertRefused(demo.send(csrf(demo, method, path)), 403, "wrong-role");
            assertThat(SERVICES.received).hasSize(1);
        }
    }

    @Test
    void theOpenPathsCarryNobody() {
        for (var path : List.of("card.html?pk=pk_a&parent=http%3A%2F%2F127.0.0.1%3A31140", "card.js", "card.css", "key")) {
            SERVICES.received.clear();
            assertThat(demo.send(forged(demo.request("GET", "/v1/elements/" + path, null))).statusCode()).isEqualTo(200);
            assertForwarded("card-vault", "/v1/elements/" + path, "token-vault", null, null);
        }
        for (var service : Services.NAMES) {
            SERVICES.received.clear();
            assertThat(send(forged(demo.request("GET", "/api/docs/" + service, null))).statusCode()).isEqualTo(200);
            assertForwarded(service, "/v3/api-docs", token(service), null, null);
        }
    }

    @Test
    void whatNobodyOwnsIs404OnceSignedInAndNothingInternalIsRouted() {
        for (var path : List.of("/api/refunds", "/api/internal/signing-keys/pk_a", "/api", "/api/docs/nobody",
                "/api/payments/pi_a/secrets")) {
            assertRefused(demo.get(path), 404, "not-found");
            assertRefused(demo.send("POST", path, "{}"), 404, "not-found");
        }
        assertRefused(operator.get("/api/operator/secrets"), 404, "not-found");
        assertRefused(new Browser(port).get("/api/refunds"), 401, "not-signed-in");
        for (var path : List.of("/internal/signing-keys/pk_a", "/authorizations", "/inquiries", "/reversals",
                "/settlement-files", "/actuator/env", "/v3/api-docs", "/dashboard/payments", "/operator/ledger")) {
            demo.get(path);
            demo.send("POST", path, "{}");
        }
        assertThat(SERVICES.received).isEmpty();
    }

    private void assertForwarded(String service, String target, String token, String merchant, String user) {
        var forwarded = SERVICES.onlyOne();
        assertThat(forwarded.service()).isEqualTo(service);
        assertThat(forwarded.target()).isEqualTo(target);
        assertThat(forwarded.headers().get("X-Caller-Token")).containsExactly(token);
        assertThat(forwarded.headers().get("X-Merchant-Id")).isEqualTo(merchant == null ? null : List.of(merchant));
        assertThat(forwarded.headers().get("X-User")).isEqualTo(user == null ? null : List.of(user));
        for (var dropped : List.of("Cookie", "Authorization", "X-Api-Key", "X-Signature", "X-Nonce", "X-Timestamp")) {
            assertThat(forwarded.headers().get(dropped)).as(dropped).isNull();
        }
    }

    private static String token(String service) {
        return switch (service) {
            case "payment-service" -> "token-payments";
            case "card-vault" -> "token-vault";
            case "reconciliation-service" -> "token-reconciliation";
            case "webhook-service" -> "token-webhooks";
            case "card-network" -> "token-network";
            default -> "token-shop";
        };
    }

    /** What an attacker adds to a request they are allowed to make. */
    private static HttpRequest.Builder forged(HttpRequest.Builder request) {
        FORGED.forEach(name -> request.header(name, "forged"));
        request.header("x-merchant-id", "m_other");
        if (request.build().headers().firstValue("X-Api-Key").isEmpty()) {
            request.header("X-Api-Key", "pk_x").header("X-Signature", "v1=x").header("X-Nonce", "n")
                    .header("X-Timestamp", "1");
        }
        return request.header("Authorization", "Bearer x");
    }

    private static HttpRequest.Builder csrf(Browser browser, String method, String path) {
        return browser.request(method, path, null).header("X-XSRF-TOKEN", browser.cookies.get("XSRF-TOKEN"));
    }

    private HttpRequest.Builder anonymous(String method, String path) {
        return new Browser(port).request(method, path, null);
    }
}
