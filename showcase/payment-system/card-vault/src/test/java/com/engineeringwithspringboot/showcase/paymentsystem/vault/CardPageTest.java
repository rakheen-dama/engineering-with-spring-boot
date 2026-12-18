package com.engineeringwithspringboot.showcase.paymentsystem.vault;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The card fields' files and headers (contracts/card-fields.md, "Embedding it"). */
class CardPageTest extends VaultTest {

    @Test
    void theShopsPageMayEmbedTheFields() {
        var page = get("/v1/elements/card.html?pk=pk_test&parent=http%3A%2F%2F127.0.0.1%3A31140", GATEWAY);

        assertThat(page.getStatusCode().value()).isEqualTo(200);
        assertThat(page.getBody()).contains("data-testid=\"card-number\"");
        var headers = page.getHeaders();
        assertThat(headers.get("Content-Security-Policy")).containsExactly("default-src 'none'; script-src 'self'; "
                + "style-src 'self'; connect-src 'self'; base-uri 'none'; form-action 'none'; "
                + "frame-ancestors http://127.0.0.1:31140");
        assertThat(headers.getFirst("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(headers.getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(headers.getCacheControl()).isEqualTo("no-store");
        assertThat(headers.getContentType()).hasToString("text/html;charset=UTF-8");
    }

    @Test
    void noOtherPageMay() {
        for (var parent : new String[] {"http%3A%2F%2Flocalhost%3A31140", "http%3A%2F%2F127.0.0.1%3A31140%2F", "%2A", "",
                "http%3A%2F%2F127.0.0.1%3A31140%20https%3A%2F%2Fevil.example",
                "http%3A%2F%2F127.0.0.1%3A31140&parent=https%3A%2F%2Fevil.example"}) {
            var page = get("/v1/elements/card.html?pk=pk_test&parent=" + parent, GATEWAY);
            assertThat(page.getStatusCode().value()).isEqualTo(400);
            assertThat(page.getBody()).contains("\"code\":\"parent-not-allowed\"");
            assertThat(page.getHeaders().containsHeader("Content-Security-Policy")).isFalse();
        }
        assertThat(get("/v1/elements/card.html?pk=pk_test", GATEWAY).getBody()).contains("\"code\":\"invalid-request\"");
    }

    @Test
    void theScriptTheStyleAndTheKey() {
        assertThat(get("/v1/elements/card.js", GATEWAY).getHeaders().getContentType()).hasToString("text/javascript;charset=UTF-8");
        assertThat(get("/v1/elements/card.css", GATEWAY).getHeaders().getContentType()).hasToString("text/css;charset=UTF-8");
        assertThat(get("/v1/elements/key", GATEWAY).getHeaders().getCacheControl()).isEqualTo("no-store");
        var jwk = key().get("jwk");
        assertThat(jwk.propertyNames()).containsExactlyInAnyOrder("kty", "alg", "use", "kid", "n", "e");
        assertThat(jwk.get("kid")).isEqualTo(key().get("keyId"));
    }

    @Test
    void eachCallerHasItsOwnPaths() {
        assertThat(get("/v1/elements/key", PAYMENTS).getStatusCode().value()).isEqualTo(403);
        assertThat(post("/v1/tokens", PAYMENTS, MERCHANT, "{}").status()).isEqualTo(403);
        assertThat(post("/internal/authorizations", GATEWAY, MERCHANT, "{}").status()).isEqualTo(403);
    }
}
