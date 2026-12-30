package com.engineeringwithspringboot.showcase.uber.city.push;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.uber.city.support.App;
import com.engineeringwithspringboot.showcase.uber.city.support.CityTest;
import com.engineeringwithspringboot.showcase.uber.city.support.FakeKerbline;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The push provider: what matching-service hands in comes out at each of the driver's phones (contracts/phone.md, "Push"). */
class PushTest {

    private static final String OFFER = "5f0c1c5e-7a0b-4a51-9d0c-3f1c2b7a9e10";
    private static final String READY = "event: ready\ndata: {}\n\n";
    private static final String PUSHED = "event: offer\ndata: {\"offerId\":\"" + OFFER + "\",\"expiresAt\":\"2026-12-30T09:00:13.250Z\"}\n\n";

    private final FakeKerbline kerbline = new FakeKerbline();
    private final HttpClient http = HttpClient.newHttpClient();

    @AfterEach
    void close() {
        http.shutdownNow();
        kerbline.close();
    }

    /** With two places for requests: streams don't count, or a hundred drivers would close the city. */
    @Test
    void allOfADriversPhonesGetItAndNobodyElses() throws Exception {
        try (var app = new App(kerbline.url(), "--API_MAX_CONCURRENT_REQUESTS=2").ready()) {
            var first = open(app, "dee");
            var second = open(app, "dee");
            var other = open(app, "eli");
            for (var stream : new HttpResponse<?>[] {first, second, other}) {
                assertThat(stream.statusCode()).isEqualTo(200);
                assertThat(stream.headers().firstValue("Content-Type").orElseThrow()).startsWith("text/event-stream");
                assertThat(read((InputStream) stream.body(), READY)).isEqualTo(READY);
            }
            assertThat(app.push("dee", OFFER).status()).isEqualTo(202);
            assertThat(readPastBeats(first.body(), PUSHED)).isEqualTo(PUSHED);
            assertThat(readPastBeats(second.body(), PUSHED)).isEqualTo(PUSHED);
            long began = System.nanoTime();
            assertThat(read(other.body(), ": beat\n\n")).as("a sign of life, and no offer").isEqualTo(": beat\n\n");
            assertThat(read(other.body(), ": beat\n\n")).isEqualTo(": beat\n\n");
            assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(5));

            first.body().close();
            second.body().close();
            http.shutdownNow();
            await("the places come back").atMost(Duration.ofSeconds(10)).until(() -> app.context.getBean(PushStreams.class).listening() == 0);
        }
    }

    @Test
    void switchedOffItTakesNothing() {
        try (var app = new App(kerbline.url()).ready()) {
            assertThat(app.api.send("PUT", CityTest.GATEWAY, "gwen", "/api/city/partners/push", "{\"answering\": false}").status()).isEqualTo(200);
            var refused = app.push("dee", OFFER);
            assertThat(refused.status()).isEqualTo(503);
            assertThat(refused.code()).isEqualTo("push-refused");
            assertThat(refused.headers().firstValue("Retry-After")).hasValue("1");
            app.api.send("PUT", CityTest.GATEWAY, "gwen", "/api/city/partners/push", "{\"answering\": true}");
            assertThat(app.push("dee", OFFER).status()).isEqualTo(202);
        }
    }

    @Test
    void whatIsNoPushIsRefused() {
        try (var app = new App(kerbline.url())) {
            for (var body : new String[] {"{}", "{\"offerId\":\"x\",\"expiresAt\":\"2026-12-30T09:00:13.250Z\"}",
                    "{\"offerId\":\"" + OFFER + "\",\"expiresAt\":\"2026-12-30T09:00:13.250Z\",\"riderName\":\"Ada\"}"}) {
                assertThat(app.api.send("POST", CityTest.MATCHING, null, "/push/dee", body).code()).as(body).isEqualTo("invalid-request");
            }
            assertThat(app.api.send("POST", CityTest.MATCHING, null, "/push/Dee", "{}").code()).isEqualTo("invalid-request");
        }
    }

    /** Push and maps are partners of Kerbline whether or not there is a demo; the rest of the city isn't there. */
    @Test
    void withoutTheDemoThePartnersAnswerAndNothingElseIsThere() {
        try (var app = new App(kerbline.url(), "--DEMO=false")) {
            assertThat(app.push("dee", OFFER).status()).isEqualTo(202);
            assertThat(app.api.send("GET", CityTest.RIDE, null, "/maps/route?fromLat=1&fromLng=1&toLat=1&toLng=1", null).status()).isEqualTo(200);
            for (var path : new String[] {"/api/city", "/api/city/people", "/api/driver/push"}) {
                assertThat(app.api.get("gwen", path).code()).as(path).isEqualTo("not-found");
            }
            assertThat(kerbline.requests).as("nobody is introduced").isEmpty();
        }
    }

    /** Spring answers HEAD with whatever answers GET: a stream without a body, which never notices that nobody is there. */
    @Test
    void onlyGetOpensAStream() {
        try (var app = new App(kerbline.url())) {
            for (var method : new String[] {"HEAD", "POST", "DELETE"}) {
                var refused = app.api.send(method, CityTest.GATEWAY, "dee", "/api/driver/push", null);
                assertThat(refused.status()).as(method).isEqualTo(405);
                assertThat(refused.headers().firstValue("Allow")).as(method).hasValue("GET");
            }
            assertThat(app.context.getBean(PushStreams.class).listening()).isZero();
        }
    }

    /** A graceful stop would wait for them for as long as it may. */
    @Test
    void aCityThatStopsEndsThem() throws Exception {
        var app = new App(kerbline.url()).ready();
        var stream = open(app, "dee");
        read(stream.body(), READY);
        long began = System.nanoTime();
        app.close();
        assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(6));
        assertThat(new String(stream.body().readAllBytes(), UTF_8)).as("it ends, it doesn't break").matches("(: beat\n\n)*");
    }

    private HttpResponse<InputStream> open(App app, String driver) throws Exception {
        var port = app.context.getEnvironment().getRequiredProperty("local.server.port");
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/driver/push")).timeout(Duration.ofSeconds(10))
                .header("X-Caller-Token", CityTest.GATEWAY).header("X-User-Id", driver).header("Accept", "text/event-stream").build(),
                BodyHandlers.ofInputStream());
    }

    private static String read(InputStream stream, String expected) throws IOException {
        return new String(stream.readNBytes(expected.length()), UTF_8);
    }

    private static String readPastBeats(InputStream stream, String expected) throws IOException {
        var beat = ": beat\n\n";
        while (true) {
            var start = read(stream, beat);
            if (!start.equals(beat)) {
                return start + new String(stream.readNBytes(expected.length() - beat.length()), UTF_8);
            }
        }
    }
}
