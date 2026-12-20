package com.engineeringwithspringboot.showcase.strava.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.http.HttpRequest.BodyPublishers;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Phones that lose their signal in the middle of a request must not keep a healthy service from everybody else. Nothing is set
 * here: these are gateway.yaml's own limits, which is why the tests take as long as they do.
 */
@ExtendWith(OutputCaptureExtension.class)
class SlowPhonesTest extends EdgeTest {

    private static final int PLACES = 60;                         // a service's, api.max-requests-per-service
    private static final String LARGE = "/api/leaderboards/RIDE";
    private static final String SMALL = "/api/leaderboards/RUN";

    private static final int LARGE_ANSWER = 6_000_000;            // more than the buffers on the way take

    private final List<Socket> phones = new ArrayList<>();
    private volatile boolean over;

    @AfterEach
    synchronized void hangUp() {
        over = true;
        for (var phone : phones) {
            try {
                phone.close();
            } catch (IOException e) {
                // closed
            }
        }
    }

    @Test
    void uploadsThatStopHalfwayLeaveRoomForReadingAndGiveTheirPlacesBack() throws IOException {
        var stopped = new ArrayList<Socket>();
        for (int i = 0; i < PLACES; i++) {
            stopped.add(open("PUT " + POINTS, "Content-Length: 34000", "1".repeat(12_000), 0));
        }
        await().atMost(Duration.ofSeconds(4)).until(() -> upload() == 503);
        for (int i = 0; i < 20; i++) {
            assertThat(get("/api/feed", BEN).statusCode()).as("reading").isEqualTo(200);
        }

        await().atMost(Duration.ofSeconds(10)).until(() -> upload() == 200);

        var heard = new ArrayList<String>();
        for (var phone : stopped) {
            heard.add(firstLine(phone));
        }
        assertThat(heard).containsOnly("HTTP/1.1 503", "HTTP/1.1 408");
        assertThat(heard).filteredOn("HTTP/1.1 408"::equals).as("half of the places").hasSize(PLACES / 2);
    }

    @Test
    void readersThatStopInTheMiddleOfAnAnswerGiveTheirPlacesBack() throws IOException {
        SERVICES.answer(Services.LEADERBOARD, exchange -> {
            if (exchange.getRequestURI().getPath().equals(LARGE)) {
                large(exchange);
            } else {
                Services.json(exchange, 200, "{}");
            }
        });
        for (int i = 0; i < PLACES; i++) {
            open("GET " + LARGE, "Accept: */*", "", 4096);
        }
        await().atMost(Duration.ofSeconds(4)).until(() -> get(SMALL, BEN).statusCode() == 503);

        await().atMost(Duration.ofSeconds(12)).until(() -> get(SMALL, BEN).statusCode() == 200);
    }

    /** The one answer that can be large is a route (50,000 points are 1.7 MB): who stops reading one holds a place as long. */
    @Test
    void readersOfRoutesThatStopLeaveRoomForTheFeed() throws IOException {
        SERVICES.answer(Services.ACTIVITY, exchange -> {
            if (exchange.getRequestURI().getPath().endsWith("/route")) {
                large(exchange);
            } else {
                Services.json(exchange, 200, "{}");
            }
        });
        var readers = new ArrayList<Socket>();
        for (int i = 0; i < PLACES; i++) {
            readers.add(open("GET " + ACTIVITY + "/route", "Accept: */*", "", 4096));
        }
        long until = System.nanoTime() + Duration.ofSeconds(6).toNanos();
        while (System.nanoTime() < until) {
            assertThat(get("/api/feed", BEN).statusCode()).as("the feed, beside readers who stopped").isEqualTo(200);
        }
        var heard = new ArrayList<String>();
        for (var reader : readers) {
            heard.add(firstLine(reader));
        }
        assertThat(heard).as("half of the places").filteredOn("HTTP/1.1 503"::equals).hasSize(PLACES / 2);
    }

    /** Something always arrives, so nobody is silent; it just never ends. And a page that comes back after a while is welcome. */
    @Test
    void whateverTricklesHasAnEnd(CapturedOutput log) throws Exception {
        var cutOff = new CountDownLatch(1);
        SERVICES.answer(Services.LEADERBOARD, exchange -> {
            try {
                large(exchange);
            } catch (IOException e) {
                cutOff.countDown();
                throw e;
            }
        });
        SERVICES.answer(Services.ACTIVITY, exchange -> {
            exchange.sendResponseHeaders(200, 1_000);
            for (int i = 0; i < 1_000 && !over; i++) {
                exchange.getResponseBody().write(' ');
                exchange.getResponseBody().flush();
                pause(1_000);
            }
        });
        var threads = Executors.newVirtualThreadPerTaskExecutor();
        try {
            var drop = threads.submit(timed(() -> send(1, 3_000)));
            var steady = threads.submit(timed(() -> send(1_500, 1_000)));
            var reader = threads.submit(timed(() -> {
                var phone = open("GET " + LARGE, "Accept: */*", "", 0);
                while (cutOff.getCount() > 0 && !over) {
                    phone.getInputStream().readNBytes(32_768);          // 64 KB/s
                    pause(500);
                }
                return "cut off";
            }));
            var service = threads.submit(timed(() -> firstLine(open("GET /api/friends", "Accept: */*", "", 0))));
            var back = threads.submit(() -> {
                var page = open("GET /api/meta", "Accept: */*", "", 0);
                assertThat(page.getInputStream().readNBytes(12)).asString(UTF_8).isEqualTo("HTTP/1.1 200");
                pause(8_000);
                page.getOutputStream().write("GET /nothing.txt HTTP/1.1\r\nHost: a\r\nConnection: close\r\n\r\n".getBytes(UTF_8));
                return new String(page.getInputStream().readAllBytes(), UTF_8);
            });

            assertThat(back.get(30, TimeUnit.SECONDS)).as("8 s later on the same connection").contains("HTTP/1.1 404");
            assertEnded(drop.get(60, TimeUnit.SECONDS), "HTTP/1.1 408", 14, 22);
            assertEnded(steady.get(60, TimeUnit.SECONDS), "HTTP/1.1 408", 14, 22);
            assertThat(log.getAll()).as("a slow phone is no outage").doesNotContain("isn't answering", "broke off", "\tat ");
            assertEnded(service.get(60, TimeUnit.SECONDS), "HTTP/1.1 504", 28, 40);
            assertEnded(reader.get(60, TimeUnit.SECONDS), "cut off", 25, 45);
        } finally {
            hangUp();
            threads.shutdownNow();
        }
        assertThat(log.getAll().lines().filter(line -> line.contains("isn't answering"))).singleElement().asString()
                .contains("activity-service:friends").doesNotContain("/api/");
        assertThat(log.getAll()).as("nor is a slow reader").doesNotContain("leaderboard-service", "\tat ");
        assertThat(get(SMALL, BEN).statusCode()).isEqualTo(200);
    }

    private record Ended(String how, Duration after) {
    }

    private static void assertEnded(Ended ended, String how, int earliest, int latest) {
        assertThat(ended.how()).isEqualTo(how);
        assertThat(ended.after()).as(how).isBetween(Duration.ofSeconds(earliest), Duration.ofSeconds(latest));
    }

    private static Callable<Ended> timed(Callable<String> what) {
        return () -> {
            long began = System.nanoTime();
            return new Ended(what.call(), Duration.ofNanos(System.nanoTime() - began));
        };
    }

    /** A live update of 60 KB, so much of it at a time, until somebody answers. */
    private String send(int bytes, int everyMillis) throws IOException {
        var phone = open("POST " + LIVE, "Content-Length: 60000", "", 0);
        for (int sent = 0; sent < 60_000; sent += bytes) {
            if (phone.getInputStream().available() > 0) {
                return firstLine(phone);
            }
            phone.getOutputStream().write(" ".repeat(bytes).getBytes(UTF_8));
            pause(everyMillis);
        }
        return firstLine(phone);
    }

    private static void large(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, LARGE_ANSWER);
        var piece = " ".repeat(10_000).getBytes(UTF_8);          // the server keeps a buffer as large as the largest write
        for (int sent = 0; sent < LARGE_ANSWER; sent += piece.length) {
            exchange.getResponseBody().write(piece);
        }
        exchange.close();
    }

    private int upload() {
        return send(request("PUT", POINTS, BEN).PUT(BodyPublishers.ofByteArray(new byte[34_000]))).statusCode();
    }

    private synchronized Socket open(String requestLine, String header, String body, int receiveBuffer) throws IOException {
        var phone = new Socket();
        phones.add(phone);
        if (receiveBuffer > 0) {
            phone.setReceiveBufferSize(receiveBuffer);
        }
        phone.connect(new InetSocketAddress("127.0.0.1", port));
        phone.setSoTimeout(60_000);
        phone.getOutputStream().write((requestLine + " HTTP/1.1\r\nHost: a\r\nX-Acting-As: ada\r\n" + header + "\r\n\r\n" + body).getBytes(UTF_8));
        return phone;
    }

    /** The status alone. */
    private static String firstLine(Socket phone) throws IOException {
        return new String(phone.getInputStream().readNBytes(12), UTF_8);
    }

    private static void pause(int millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
