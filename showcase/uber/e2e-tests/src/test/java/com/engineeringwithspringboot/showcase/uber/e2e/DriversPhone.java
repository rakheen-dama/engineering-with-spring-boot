package com.engineeringwithspringboot.showcase.uber.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A driver's phone, on duty: it pings every 5 s, listens for pushes, and leaves the answers to the test (contracts/phone.md). */
final class DriversPhone implements AutoCloseable {

    private final Caller driver;
    private final HttpClient http = HttpClient.newHttpClient();
    private final BlockingQueue<JsonNode> offers = new LinkedBlockingQueue<>();
    private final ScheduledExecutorService pinging = Executors.newSingleThreadScheduledExecutor();
    private final String session = UUID.randomUUID().toString();
    private final InputStream stream;
    private long seq;
    private double lat;
    private double lng;

    DriversPhone(Caller driver, double lat, double lng) throws Exception {
        this.driver = driver;
        var answer = http.send(HttpRequest.newBuilder(URI.create(driver.url() + "/api/driver/push")).header("X-Acting-As", driver.actingAs())
                .timeout(Duration.ofSeconds(10)).build(), BodyHandlers.ofInputStream());
        assertThat(answer.statusCode()).isEqualTo(200);
        stream = answer.body();
        Thread.ofVirtual().start(this::listen);
        moveTo(lat, lng);
        pinging.scheduleWithFixedDelay(this::ping, 5, 5, TimeUnit.SECONDS);
    }

    private void listen() {
        try (var lines = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            var event = "";
            for (var line = lines.readLine(); line != null; line = lines.readLine()) {
                if (line.startsWith("event: ")) {
                    event = line.substring(7);
                } else if (line.startsWith("data: ") && event.equals("offer")) {
                    offers.add(JsonMapper.shared().readTree(line.substring(6)));
                }
            }
        } catch (IOException e) {
            // hung up
        }
    }

    /** They are there now, and Kerbline knows. */
    synchronized void moveTo(double lat, double lng) {
        this.lat = lat;
        this.lng = lng;
        assertThat(ping()).isEqualTo(204);
    }

    private synchronized int ping() {
        return driver.send("POST", "/api/driver/position", Map.of("session", session, "seq", ++seq, "lat", lat, "lng", lng)).statusCode();
    }

    /** The next push: that there is an offer, and which. */
    String awaitOffer(int seconds) throws InterruptedException {
        var push = offers.poll(seconds, TimeUnit.SECONDS);
        assertThat(push).as("an offer within %d s", seconds).isNotNull();
        return push.required("offerId").asString();
    }

    void goOffDuty() {
        pinging.shutdownNow();
        synchronized (this) {                                       // after the ping that is under way
            driver.ask(204, "POST", "/api/driver/off-duty", Map.of("session", session));
        }
    }

    @Override
    public void close() throws IOException {
        pinging.shutdownNow();
        stream.close();
        http.shutdownNow();
    }
}
