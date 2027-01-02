package com.engineeringwithspringboot.showcase.instagram.processing.web;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

/** A token that isn't one ends the start: whoever guessed it could call as the gateway. */
class CallerTokensTest {

    /** The first is what the config says when the variable isn't set: Spring leaves the text as it is. */
    @ParameterizedTest
    @ValueSource(strings = {"${GATEWAY_TO_PROCESSING_TOKEN}", "", "short", "                    "})
    void notAToken(String token) {
        assertThatThrownBy(() -> new CallerTokens(new MockEnvironment().withProperty("callers.gateway", token)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("callers.gateway");
    }

    @Test
    void aToken() {
        assertThatCode(() -> new CallerTokens(new MockEnvironment().withProperty("callers.gateway", "a-token-of-a-good-length")))
                .doesNotThrowAnyException();
    }
}
