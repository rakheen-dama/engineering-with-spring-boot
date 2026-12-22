package com.engineeringwithspringboot.showcase.strava.activity.web;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

class CallerTokensTest {

    /** Started all the same, the service would take the text itself for the gateway's token, and everybody can read that. */
    @ParameterizedTest
    @ValueSource(strings = {"${GATEWAY_TO_ACTIVITY_TOKEN}", "", "short", "                    "})
    void aTokenThatIsNoneStopsTheStart(String token) {
        assertThatThrownBy(() -> new CallerTokens(new MockEnvironment().withProperty("callers.gateway", token)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("callers.gateway");
    }

    @Test
    void aRealOneDoesNot() {
        assertThatCode(() -> new CallerTokens(new MockEnvironment().withProperty("callers.gateway", "0123456789abcdef0123456789abcdef")))
                .doesNotThrowAnyException();
    }
}
