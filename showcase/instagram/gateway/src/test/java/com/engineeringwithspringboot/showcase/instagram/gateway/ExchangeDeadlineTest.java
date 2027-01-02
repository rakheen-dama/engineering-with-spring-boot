package com.engineeringwithspringboot.showcase.instagram.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.Map;
import org.apache.hc.client5.http.HttpRoute;
import org.apache.hc.client5.http.classic.ExecChain;
import org.apache.hc.client5.http.classic.ExecRuntime;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.HttpHost;
import org.junit.jupiter.api.Test;

/** An exchange ends one way: with its answer, which nothing cuts off afterwards, or with the timeout. */
class ExchangeDeadlineTest {

    private final HttpPost request = mock(HttpPost.class);
    private final ClassicHttpResponse answer = mock(ClassicHttpResponse.class);
    private final ExecChain.Scope scope = new ExecChain.Scope("test", new HttpRoute(new HttpHost("service", 80)), request,
            mock(ExecRuntime.class), HttpClientContext.create());

    @Test
    void anAnswerInTimeIsLeftAlone() throws Exception {
        try (var deadline = new ExchangeDeadline(properties(200))) {
            assertThat(deadline.execute(request, scope, (r, s) -> answer)).isSameAs(answer);
            Thread.sleep(400);                                        // past the deadline: the caller is still reading it
            verify(request, never()).cancel();
        }
    }

    /** The alarm went off while the answer was coming in: its connection is being closed, so it can't be used. */
    @Test
    void anAnswerAfterTheDeadlineIsATimeout() {
        try (var deadline = new ExchangeDeadline(properties(50))) {
            assertThatThrownBy(() -> deadline.execute(request, scope, (r, s) -> {
                verify(request, timeout(5_000)).cancel();             // it has gone off
                return answer;
            })).isInstanceOf(SocketTimeoutException.class);
            assertThat(org.mockito.Mockito.mockingDetails(answer).getInvocations()).as("the answer is closed").hasSize(1);
        }
    }

    private static GatewayProperties properties(int timeoutMillis) {
        return new GatewayProperties(Map.of(), Map.of(), true, Duration.ofMillis(timeoutMillis), null, null, "", "", "", "");
    }
}
