package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;

/** A captured request sent to two gateways at the same moment: one of them lets it through. */
class NonceRaceTest extends EdgeTest {

    @Autowired
    Environment environment;

    @Test
    void oneNonceUsedTwiceAtOnceOnTwoGatewaysWorksOnce() throws Exception {
        try (var second = SecondGateway.start(environment, "SESSION_COOKIE_SECURE=true");
             var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            int[] ports = {port, second.port()};
            for (int round = 0; round < 20; round++) {
                SERVICES.received.clear();
                var captured = Signed.charge("order-" + round);
                var together = new CountDownLatch(1);
                var answers = new java.util.ArrayList<java.util.concurrent.Future<HttpResponse<String>>>();
                for (int i = 0; i < 4; i++) {
                    int target = ports[i % 2];
                    answers.add(workers.submit(() -> {
                        together.await();
                        return Browser.exchange(captured.to(target));
                    }));
                }
                together.countDown();

                int refused = 0;
                for (var answer : answers) {
                    if (answer.get().statusCode() != 200) {
                        assertRefused(answer.get(), 401, "nonce-reused");
                        refused++;
                    }
                }
                assertThat(SERVICES.received).as("round %d", round).hasSize(1);
                assertThat(refused).isEqualTo(3);
            }
        }
    }

    /** Also what the second gateway is for: sessions are shared, and cookies are Secure outside this laptop. */
    @Test
    void aSessionFromOneGatewayWorksOnTheOther() {
        try (var second = SecondGateway.start(environment, "SESSION_COOKIE_SECURE=true")) {
            var demo = Browser.signedIn(port, "demo");
            var there = new Browser(second.port());
            there.cookies.putAll(demo.cookies);
            assertThat(there.get("/api/session").body()).contains("\"username\":\"demo\"");

            var fresh = new Browser(second.port());
            fresh.get("/api/session");
            var signIn = fresh.signIn("demo", "demo-password");
            assertThat(signIn.headers().allValues("Set-Cookie")).hasSize(2).allMatch(c -> c.contains("Secure"));
        }
    }
}
