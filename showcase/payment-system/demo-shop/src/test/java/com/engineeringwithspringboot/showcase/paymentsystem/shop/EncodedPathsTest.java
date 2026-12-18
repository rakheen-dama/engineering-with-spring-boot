package com.engineeringwithspringboot.showcase.paymentsystem.shop;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;

/** The shop's pages are open to everyone, its controls are not, however their address is written. */
class EncodedPathsTest extends ShopTest {

    @ParameterizedTest
    @ValueSource(strings = {"/demo/requests", "/%64emo/requests", "/d%65mo/webhook-mode", "/%64%65%6D%6F/webhooks",
            "/v3/%61pi-docs", "/%763/api-docs"})
    void noControlWithoutAToken(String path) {
        assertThat(http().send(HttpMethod.GET, path, null).status()).isEqualTo(401);
        assertThat(http().send(HttpMethod.GET, path, null, "X-Caller-Token", "nobody's-token-at-all").status()).isEqualTo(401);
    }

    @ParameterizedTest
    @ValueSource(strings = {"//demo/requests", "/demo%2Frequests", "/%2564emo/requests", "/DEMO/requests", "/demo%3B/requests"})
    void norByAnAddressThatOnlyLooksLikeOne(String path) {
        assertThat(http().send(HttpMethod.GET, path, null).status()).isBetween(400, 404);
    }
}
