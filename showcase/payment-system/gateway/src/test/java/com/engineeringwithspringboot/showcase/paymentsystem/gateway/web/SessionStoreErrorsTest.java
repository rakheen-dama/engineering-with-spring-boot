package com.engineeringwithspringboot.showcase.paymentsystem.gateway.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class SessionStoreErrorsTest {

    private final SessionStoreErrors errors = new SessionStoreErrors();
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    /** Spring Session saves once more after the answer. If the user has signed out by then, the answer was still right. */
    @Test
    void anAnswerThatHasGoneOutIsLeftWhole() throws Exception {
        errors.doFilter(new MockHttpServletRequest(), response, (request, answer) -> {
            answer.getWriter().write("{}");
            answer.flushBuffer();
            throw new IllegalStateException("Session was invalidated");
        });

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).isEqualTo("{}");
    }

    /** Half an answer of a service's must not look like a whole one: the connection has to break. */
    @Test
    void anythingElseStillBreaksTheConnection() {
        assertThatThrownBy(() -> errors.doFilter(new MockHttpServletRequest(), response, (request, answer) -> {
            answer.flushBuffer();
            throw new IllegalStateException("payment-service broke off its answer");
        })).hasMessageContaining("broke off");
    }
}
