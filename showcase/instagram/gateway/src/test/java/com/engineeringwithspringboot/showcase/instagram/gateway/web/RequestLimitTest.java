package com.engineeringwithspringboot.showcase.instagram.gateway.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.FilterChain;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestLimitTest {

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final RequestLimit limit = new RequestLimit(2, 1, 1, 1, meters);
    private final CountDownLatch arrived = new CountDownLatch(2);
    private final CountDownLatch goOn = new CountDownLatch(1);
    private final AtomicInteger worked = new AtomicInteger();
    private final FilterChain holding = (request, response) -> {
        worked.incrementAndGet();
        arrived.countDown();
        try {
            goOn.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    };

    @BeforeEach
    void started() {
        limit.open();
    }

    /** Before that the gateway can't forward, and would answer 500. */
    @Test
    void nobodyIsLetInBeforeTheGatewayHasStarted() throws Exception {
        var notYet = new MockHttpServletResponse();
        new RequestLimit(2, 1, 1, 1, meters).doFilter(new MockHttpServletRequest("GET", "/"), notYet, holding);
        assertThat(notYet.getStatus()).isEqualTo(503);
        assertThat(notYet.getHeader("Retry-After")).isEqualTo("1");
        assertThat(worked).hasValue(0);
    }

    @Test
    void oneTooManyIsRefusedAtOnceAndAPlaceComesBack() throws Exception {
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                for (int i = 0; i < 2; i++) {
                    threads.submit(() -> send(holding));
                }
                assertThat(arrived.await(10, TimeUnit.SECONDS)).isTrue();

                var refused = send(holding);
                assertThat(refused.getStatus()).isEqualTo(503);
                assertThat(refused.getHeader("Retry-After")).isEqualTo("1");
                assertThat(refused.getContentType()).startsWith("application/problem+json");
                assertThat(refused.getContentAsString()).contains("\"code\":\"busy\"");
                assertThat(worked).as("nothing behind the limit saw it").hasValue(2);
                assertThat(meters.counter("api.requests.refused").count()).isEqualTo(1);
            } finally {
                goOn.countDown();
            }
        }
        assertThat(send(holding).getStatus()).isEqualTo(200);
    }

    /** Each kind has places of its own: who holds all of one shuts out nobody who wants another. */
    @ParameterizedTest
    @CsvSource({"/swagger-ui/swagger-ui-bundle.js, /webjars/swagger-ui/x.js, / /assets/a.js /api/people /api/docs/gateway",
            "/swagger-ui.html, /swagger-ui/index.html, / /assets/a.js /api/people",
            "/assets/hls.js, /assets/index.js, / /people/ben /favicon.svg /swagger-ui/a.js /api/people",
            "/, /people/ben, /assets/a.js /swagger-ui/a.js /api/people"})
    void aKindOfFilesIsShutOutByItselfOnly(String held, String sameKind, String others) throws Exception {
        var inside = new CountDownLatch(1);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                threads.submit(() -> send(held, (request, response) -> {
                    inside.countDown();
                    holding.doFilter(request, response);
                }));
                assertThat(inside.await(10, TimeUnit.SECONDS)).isTrue();

                assertThat(send(sameKind, passing).getStatus()).isEqualTo(503);
                for (var other : others.split(" ")) {
                    assertThat(send(other, passing).getStatus()).as(other).isEqualTo(200);
                }
            } finally {
                goOn.countDown();
            }
        }
        assertThat(send(sameKind, passing).getStatus()).isEqualTo(200);
    }

    @Test
    void aRequestThatFailsGivesItsPlaceBack() {
        for (int i = 0; i < 5; i++) {
            assertThat(catchThrowable(() -> send((request, response) -> {
                throw new IllegalStateException("broken");
            }))).hasMessage("broken");
        }
    }

    private final FilterChain passing = (request, response) -> { };

    private MockHttpServletResponse send(FilterChain chain) throws Exception {
        return send("/api/people", chain);
    }

    private MockHttpServletResponse send(String path, FilterChain chain) throws Exception {
        var response = new MockHttpServletResponse();
        limit.doFilter(new MockHttpServletRequest("GET", path), response, chain);
        return response;
    }
}
