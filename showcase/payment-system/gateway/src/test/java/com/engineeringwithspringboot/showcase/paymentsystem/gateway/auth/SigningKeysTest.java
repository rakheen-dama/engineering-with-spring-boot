package com.engineeringwithspringboot.showcase.paymentsystem.gateway.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.paymentsystem.gateway.GatewayProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.gateway.GatewayProperties.Credentials;
import com.engineeringwithspringboot.showcase.paymentsystem.gateway.GatewayProperties.Service;
import com.engineeringwithspringboot.showcase.paymentsystem.gateway.support.Refused;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/** Signing keys are kept 30 s, so a key that payment-service takes away stops working within 30 s. */
class SigningKeysTest {

    private static final String PK = "pk_test_demo";

    private record Answer(int status, String body, Duration after) {
        static Answer key(String secretKey) {
            return new Answer(200, "{\"merchantId\":\"m_demo\",\"secretKey\":\"" + secretKey + "\"}", Duration.ZERO);
        }
    }

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-18T08:00:00Z"));
    private final AtomicReference<Answer> answer = new AtomicReference<>(Answer.key("first"));
    private final AtomicInteger asked = new AtomicInteger();
    private HttpServer payments;
    private SigningKeys keys;

    @BeforeEach
    void start() throws IOException {
        payments = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        payments.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        payments.createContext("/internal/signing-keys/" + PK, exchange -> {
            asked.incrementAndGet();
            var next = answer.get();
            try {
                Thread.sleep(next.after());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            var body = next.body().getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(next.status(), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        payments.start();
        var url = "http://127.0.0.1:" + payments.getAddress().getPort();
        keys = new SigningKeys(RestClient.builder(), new GatewayProperties(
                Map.of("payment-service", new Service(url, URI.create(url), "token")), Duration.ofMinutes(5),
                new Credentials(Duration.ofMillis(500), Duration.ofSeconds(30)), List.of(), "", "", "", ""), now::get);
    }

    @AfterEach
    void stop() {
        payments.stop(0);
    }

    @Test
    void aRotatedKeyStopsWorkingWithinThirtySeconds() {
        assertThat(secretKey()).isEqualTo("first");
        answer.set(Answer.key("second"));

        later(29);
        assertThat(secretKey()).isEqualTo("first");
        assertThat(asked).hasValue(1);
        later(1);
        assertThat(secretKey()).isEqualTo("second");
    }

    @Test
    void aDisabledKeyStopsWorkingWithinThirtySeconds() {
        assertThat(secretKey()).isEqualTo("first");
        answer.set(new Answer(404, "{}", Duration.ZERO));
        later(30);

        assertThat(keys.of(PK)).isEmpty();
        answer.set(Answer.key("back"));
        later(5);
        assertThat(secretKey()).as("an unknown key is remembered for seconds only").isEqualTo("back");
    }

    @Test
    void anUnknownKeyIsNotLookedUpEveryTime() {
        answer.set(new Answer(404, "{}", Duration.ZERO));
        for (int i = 0; i < 10; i++) {
            assertThat(keys.of(PK)).isEmpty();
        }
        assertThat(asked).hasValue(1);
        later(5);
        assertThat(keys.of(PK)).isEmpty();
        assertThat(asked).hasValue(2);
    }

    /** A busy merchant's key runs out, and everybody who needs it at that moment waits for one question. */
    @Test
    void manyAtOnceAskOnce() throws Exception {
        answer.set(new Answer(200, Answer.key("first").body(), Duration.ofMillis(300)));
        assertThat(allAtOnce(50, () -> secretKey())).containsOnly("first");
        assertThat(asked).hasValue(1);

        later(30);
        answer.set(new Answer(503, "{}", Duration.ofMillis(300)));
        allAtOnce(50, () -> {
            assertUnavailable();
            return "refused";
        });
        assertThat(asked).as("one question more, and its retry").hasValue(3);
    }

    private static List<String> allAtOnce(int callers, Callable<String> call) throws Exception {
        var together = new CountDownLatch(1);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var answers = IntStream.range(0, callers).mapToObj(i -> threads.submit(() -> {
                together.await();
                return call.call();
            })).toList();
            together.countDown();
            var all = new ArrayList<String>();
            for (var answer : answers) {
                all.add(answer.get());
            }
            return all;
        }
    }

    @Test
    void withPaymentServiceFailingAKeptKeyIsUsedForItsThirtySecondsAndNoLonger() {
        assertThat(secretKey()).isEqualTo("first");
        answer.set(new Answer(503, "{}", Duration.ZERO));

        later(29);
        assertThat(secretKey()).isEqualTo("first");
        later(1);
        assertUnavailable();
        assertThat(asked).as("one retry").hasValue(3);
    }

    @Test
    void anAnswerThatIsSlowOrMakesNoSenseIsNotAnUnknownKey() {
        answer.set(new Answer(200, "{}", Duration.ZERO));
        assertUnavailable();
        answer.set(new Answer(401, "{\"code\":\"caller-unknown\"}", Duration.ZERO));
        assertUnavailable();

        answer.set(new Answer(200, Answer.key("late").body(), Duration.ofSeconds(3)));
        var started = System.nanoTime();
        assertUnavailable();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(2500));
    }

    private void assertUnavailable() {
        assertThatThrownBy(() -> keys.of(PK)).isInstanceOfSatisfying(Refused.class,
                refused -> assertThat(refused.code()).isEqualTo(Refused.Code.AUTH_UNAVAILABLE));
    }

    private String secretKey() {
        return keys.of(PK).orElseThrow().secretKey();
    }

    private void later(int seconds) {
        now.updateAndGet(t -> t.plusSeconds(seconds));
    }
}
