package com.engineeringwithspringboot.showcase.digitalwallet.funding.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A user id opens an account, so no trace may hold one, however the address was written. */
class ObservationsTest {

    @ParameterizedTest
    @ValueSource(strings = {"/people/usr_0123456789abcdefghijklmn/x", "/people/usr%5F0123456789abcdefghijklmn/x",
            "/people/%75sr_0123456789abcdefghijklmn/x"})
    void aUserIdIsHidden(String address) {
        assertThat(Observations.withoutUserIds(address)).isEqualTo("/people/usr_.../x");
    }

    @Test
    void everythingElseStaysAsItWas() {
        assertThat(Observations.withoutUserIds("/a%20b?c=100%")).isEqualTo("/a%20b?c=100%");
        assertThat(Observations.withoutUserIds("/a%20b")).isEqualTo("/a%20b");
    }
}
