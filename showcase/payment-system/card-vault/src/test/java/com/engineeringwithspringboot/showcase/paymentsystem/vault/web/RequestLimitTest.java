package com.engineeringwithspringboot.showcase.paymentsystem.vault.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.FilterChain;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestLimitTest {

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final RequestLimit limit = new RequestLimit(2, 2, meters);
    private final CountDownLatch arrived = new CountDownLatch(2);
    private final CountDownLatch goOn = new CountDownLatch(1);
    private final AtomicInteger worked = new AtomicInteger();
    private final FilterChain holding = (request, response) -> {
        worked.incrementAndGet();
        arrived.countDown();
        try {
            goOn.await(10, TimeUnit.SECONDS);       // a broken limit fails the test rather than hang it
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    };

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

    @Test
    void aRequestThatFailsGivesItsPlaceBack() {
        for (int i = 0; i < 5; i++) {
            assertThat(catchThrowable(() -> send((request, response) -> {
                throw new IllegalStateException("broken");
            }))).hasMessage("broken");
        }
    }

    @Test
    void aChargeIsNotRefusedBecauseTheCardFieldsAreBusy() throws Exception {
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                for (int i = 0; i < 2; i++) {
                    threads.submit(() -> send(holding));
                }
                assertThat(arrived.await(10, TimeUnit.SECONDS)).isTrue();

                var charge = new MockHttpServletResponse();
                limit.doFilter(new MockHttpServletRequest("POST", "/internal/authorizations"), charge, (request, response) -> { });
                assertThat(charge.getStatus()).isEqualTo(200);
                for (var other : new String[] {"/internal/nonsense", "/internal/authorizations/x"}) {
                    var refused = new MockHttpServletResponse();
                    limit.doFilter(new MockHttpServletRequest("POST", other), refused, (request, response) -> { });
                    assertThat(refused.getStatus()).as(other + " is no charge").isEqualTo(503);
                }
            } finally {
                goOn.countDown();
            }
        }
    }

    private MockHttpServletResponse send(FilterChain chain) throws Exception {
        var response = new MockHttpServletResponse();
        limit.doFilter(new MockHttpServletRequest("GET", "/"), response, chain);
        return response;
    }
}
