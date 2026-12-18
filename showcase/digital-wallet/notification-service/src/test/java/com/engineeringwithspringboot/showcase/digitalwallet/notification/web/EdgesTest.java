package com.engineeringwithspringboot.showcase.digitalwallet.notification.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.digitalwallet.notification.support.Refused;
import java.io.InputStream;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.util.unit.DataSize;

/** What comes in: text, bodies and callers; and that a code is the same whatever language the machine speaks. */
class EdgesTest {

    @ParameterizedTest
    @ValueSource(strings = {"a\0b", "half \ud800 a character", "\udc00", "turned \u202E around", "isolated \u2067"})
    void aTextThatWouldBeStoredOrShownAsAnother(String text) {
        assertThat(TextInput.problem(text)).startsWith("must not contain");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "Chloe's Café", "😀", "שלום\u200F", "a\nb"})
    void everyOtherTextIsWelcome(String text) {
        assertThat(TextInput.problem(text)).isNull();
    }

    @Test
    void twoCallersWithOneTokenStopTheService() {
        var callers = new MockEnvironment().withProperty("callers.one", "0123456789abcdef").withProperty("callers.two", "0123456789abcdef");
        assertThatThrownBy(() -> new CallerTokens(callers)).hasMessageContaining("same token")
                .hasMessageNotContaining("0123456789abcdef");
        new CallerTokens(callers.withProperty("callers.two", "another-0123456789"));
    }

    @Test
    void aBodyWithoutALengthIsCountedHoweverItIsRead() throws Exception {
        for (boolean asText : new boolean[] {true, false}) {
            var request = new MockHttpServletRequest("POST", "/") {
                @Override
                public long getContentLengthLong() {
                    return -1;
                }
            };
            request.setContent("x".repeat(100).getBytes());
            new BodyLimit(DataSize.ofBytes(99)).doFilter(request, new MockHttpServletResponse(), (counted, response) ->
                    assertThatThrownBy(() -> {
                        if (asText) {
                            counted.getReader().readLine();
                        } else {
                            InputStream body = counted.getInputStream();
                            body.readAllBytes();
                        }
                    }).isInstanceOf(BodyLimit.TooLarge.class));
        }
    }

    @Test
    void aCodeIsTheSameInTurkey() {
        var before = Locale.getDefault();
        try {
            Locale.setDefault(Locale.of("tr", "TR"));
            for (var code : Refused.Code.values()) {
                assertThat(code.key()).matches("[a-z-]+");
            }
        } finally {
            Locale.setDefault(before);
        }
    }
}
