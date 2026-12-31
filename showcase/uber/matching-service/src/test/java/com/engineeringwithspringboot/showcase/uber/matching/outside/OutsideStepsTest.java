package com.engineeringwithspringboot.showcase.uber.matching.outside;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import com.engineeringwithspringboot.showcase.uber.matching.MatchingProperties;
import com.engineeringwithspringboot.showcase.uber.matching.MatchingProperties.Peer;
import com.engineeringwithspringboot.showcase.uber.matching.search.FoundBy;
import com.engineeringwithspringboot.showcase.uber.matching.search.OfferAnswer.Result;
import com.engineeringwithspringboot.showcase.uber.matching.search.OfferState.Outcome;
import com.engineeringwithspringboot.showcase.uber.matching.search.OurMistake;
import com.engineeringwithspringboot.showcase.uber.matching.search.RideRequest;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What each step makes of the answers of contracts/openapi/internal-api.yaml. */
@ExtendWith(OutputCaptureExtension.class)
class OutsideStepsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final UUID RIDE = UUID.randomUUID();
    private static final UUID OFFER = UUID.randomUUID();
    private static final FoundBy SEARCH = new FoundBy("85bcc223fffffff", 1, 1, 400);
    private static final String OPEN = example("offer");

    private record Call(String what, String token, String body) {
    }

    private record Reply(int status, String body) {
    }

    private final List<Call> calls = new CopyOnWriteArrayList<>();
    private final Queue<Reply> replies = new ArrayDeque<>();
    private final CountDownLatch done = new CountDownLatch(1);
    private volatile boolean silent;
    private HttpServer server;
    private OutsideSteps steps;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            try (exchange) {
                calls.add(new Call(exchange.getRequestMethod() + " " + exchange.getRequestURI(), exchange.getRequestHeaders().getFirst("X-Caller-Token"),
                        new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
                if (silent) {
                    done.await(20, TimeUnit.SECONDS);
                }
                Reply reply;
                synchronized (replies) {
                    reply = replies.remove();
                }
                var body = reply.body() == null ? new byte[0] : reply.body().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", reply.status() < 400 ? "application/json" : "application/problem+json");
                exchange.sendResponseHeaders(reply.status(), body.length == 0 ? -1 : body.length);
                exchange.getResponseBody().write(body);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        var url = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        var properties = new MatchingProperties(null, new MatchingProperties.Temporal("", "", "matching"), null, new Peer(url, "token-for-ride-service"),
                new Peer(url, "token-for-location"), new Peer(url, "token-for-the-city"));
        var http = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build());
        http.setReadTimeout(Duration.ofMillis(300));
        var clients = RestClient.builder().requestFactory(http);
        steps = new OutsideSteps(new LocationClient(properties, clients.clone()), new RideClient(properties, clients.clone()),
                new PushClient(properties, clients.clone()), null, properties);
    }

    @AfterEach
    void stop() {
        done.countDown();
        server.stop(0);
    }

    @Test
    void anOfferIsMadeAndPushed() {
        reply(200, OPEN);
        reply(202, null);
        var answer = steps.offer(RIDE, OFFER, "dee", SEARCH);
        assertThat(answer.result()).isEqualTo(Result.OFFERED);
        assertThat(answer.expiresAt()).isEqualTo(Instant.parse("2026-12-30T09:00:13.250Z"));
        assertThat(calls).extracting(Call::what).containsExactly("PUT /internal/rides/" + RIDE + "/offers/" + OFFER, "POST /push/dee");
        assertThat(calls).extracting(Call::token).containsExactly("token-for-ride-service", "token-for-the-city");
        assertThat(json(calls.get(0).body())).isEqualTo(json(example("new-offer")));
        assertThat(json(calls.get(1).body())).as("nothing about the rider")
                .isEqualTo(json("{\"offerId\":\"" + OFFER + "\",\"expiresAt\":\"2026-12-30T09:00:13.250Z\"}"));
    }

    /** Gap 6. */
    @Test
    void aPushIsTriedTwice() {
        reply(200, OPEN);
        reply(503, "{\"code\":\"push-refused\"}");
        reply(202, null);
        assertThat(steps.offer(RIDE, OFFER, "dee", SEARCH).result()).isEqualTo(Result.OFFERED);

        reply(200, OPEN);
        reply(503, "{\"code\":\"push-refused\"}");
        reply(503, "{\"code\":\"push-refused\"}");
        assertThat(steps.offer(RIDE, OFFER, "dee", SEARCH).result()).isEqualTo(Result.NOT_PUSHED);

        reply(200, OPEN);
        reply(400, "{\"code\":\"invalid-request\"}");
        assertThat(steps.offer(RIDE, OFFER, "dee", SEARCH).result()).as("a mistake of ours isn't repeated").isEqualTo(Result.NOT_PUSHED);
        assertThat(replies).isEmpty();
        assertThat(calls).hasSize(8);
    }

    /** The step runs again after a crash, under the same id. */
    @ParameterizedTest
    @CsvSource({"null, false, OFFERED, 2", "null, true, NOT_PUSHED, 1", "ACCEPTED, false, OFFERED, 1", "DECLINED, true, OFFERED, 1", "WITHDRAWN, false, NOT_PUSHED, 1"})
    void anOfferThatIsThereAlready(String outcome, boolean over, Result result, int callsMade) {
        reply(200, OPEN.replace("\"outcome\": null", "\"outcome\": " + (outcome.equals("null") ? outcome : "\"" + outcome + "\""))
                .replace("\"over\": false", "\"over\": " + over));
        reply(202, null);
        assertThat(steps.offer(RIDE, OFFER, "dee", SEARCH).result()).isEqualTo(result);
        assertThat(calls).hasSize(callsMade);
    }

    @ParameterizedTest
    @CsvSource({"409, ride-closed, RIDE_CLOSED", "409, offer-open, OFFER_OPEN", "409, too-late, TOO_LATE", "409, driver-busy, DRIVER_BUSY",
            "404, not-found, RIDE_CLOSED"})
    void whyThereIsNoOffer(int status, String code, Result result) {
        reply(status, "{\"status\":" + status + ",\"code\":\"" + code + "\",\"detail\":\"x\"}");
        assertThat(steps.offer(RIDE, OFFER, "dee", SEARCH).result()).isEqualTo(result);
        assertThat(calls).as("nothing is pushed").hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({"500, true", "503, true", "408, true", "400, false", "401, false", "409, false"})
    void whatIsWorthAskingAgain(int status, boolean again) {
        reply(status, "{\"code\":\"something-else\"}");
        assertThatThrownBy(() -> steps.offer(RIDE, OFFER, "dee", SEARCH)).isInstanceOf(again ? NoAnswer.class : OurMistake.class)
                .hasMessageNotContaining("dee");
    }

    @Test
    void nobodyAnswers() {
        silent = true;
        assertThatThrownBy(() -> steps.nearby(new RideRequest(RIDE, -26.2041, 28.448121, Instant.now()), 3_000, 10)).isInstanceOf(NoAnswer.class)
                .hasMessageNotContaining("26.2041");
        assertThatThrownBy(() -> steps.giveUp(RIDE)).isInstanceOf(NoAnswer.class);
    }

    /** While one Redis is away, location-service can say for some places and not for others: that is one line in its log, and none here. */
    @Test
    void itCantSayIsAnAnswer(CapturedOutput log) {
        var ride = new RideRequest(RIDE, -26.2041, 28.448121, Instant.now());
        for (int i = 0; i < 3; i++) {
            reply(503, "{\"code\":\"positions-unavailable\"}");
            assertThatThrownBy(() -> steps.nearby(ride, 3_000, 10)).isInstanceOf(NoAnswer.class);
            reply(200, example("nearby"));
            steps.nearby(ride, 3_000, 10);
        }
        assertThat(log).doesNotContain("isn't answering").doesNotContain("is back");
        reply(500, "{\"code\":\"unexpected\"}");
        assertThatThrownBy(() -> steps.nearby(ride, 3_000, 10)).isInstanceOf(NoAnswer.class);
        assertThat(log).containsOnlyOnce("location-service isn't answering");
        // The push provider isn't ours: nobody else says it.
        reply(200, OPEN);
        reply(503, "{\"code\":\"push-refused\"}");
        reply(503, "{\"code\":\"push-refused\"}");
        assertThat(steps.offer(RIDE, OFFER, "dee", SEARCH).result()).isEqualTo(Result.NOT_PUSHED);
        assertThat(log).containsOnlyOnce("The push provider isn't answering");
    }

    @Test
    void theOtherSteps() {
        reply(200, example("nearby"));
        var found = steps.nearby(new RideRequest(RIDE, -26.2041, 28.448121, Instant.now()), 3_000, 12);
        assertThat(found.region()).isEqualTo("85bcc223fffffff");
        assertThat(found.drivers()).extracting("driverId").containsExactly("eli", "dee");

        reply(200, OPEN.replace("null", "\"WITHDRAWN\""));
        assertThat(steps.withdraw(RIDE, OFFER).outcome()).isEqualTo(Outcome.WITHDRAWN);
        reply(204, null);
        steps.giveUp(RIDE);
        assertThat(calls).extracting(Call::what).containsExactly(
                "GET /internal/drivers/nearby?lat=-26.2041&lng=28.448121&radiusMetres=3000&limit=12",
                "POST /internal/rides/" + RIDE + "/offers/" + OFFER + "/withdraw", "POST /internal/rides/" + RIDE + "/give-up");
        assertThat(calls.getFirst().token()).isEqualTo("token-for-location");
    }

    private void reply(int status, String body) {
        synchronized (replies) {
            replies.add(new Reply(status, body));
        }
    }

    private static JsonNode json(String text) {
        return JSON.readTree(text);
    }

    private static String example(String name) {
        try {
            return Files.readString(Path.of("../contracts/examples", name + ".json"));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
