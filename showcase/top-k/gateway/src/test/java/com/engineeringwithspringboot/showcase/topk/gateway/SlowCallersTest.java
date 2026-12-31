package com.engineeringwithspringboot.showcase.topk.gateway;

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
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Callers that lose their signal in the middle of a request must not keep a healthy service from everybody else. Nothing is set
 * here: these are gateway.yaml's own limits, which is why the tests take as long as they do.
 */
@ExtendWith(OutputCaptureExtension.class)
class SlowCallersTest extends EdgeTest {

    private static final Pattern CODE = Pattern.compile("\"code\":\"([a-z-]+)\"");
    private static final int PLACES = 120;                        // for handing in, and as many for the board
    private static final String LARGE = "/v1/sheets/day/2026-12-29";

    private static final int LARGE_ANSWER = 6_000_000;            // more than the buffers on the way take

    private final List<Socket> callers = new ArrayList<>();
    private volatile boolean over;

    @AfterEach
    synchronized void hangUp() {
        over = true;
        for (var caller : callers) {
            try {
                caller.close();
            } catch (IOException e) {
                // closed
            }
        }
    }

    @Test
    void bodiesThatStopHalfwayLeaveRoomForReadingAndGiveTheirPlacesBack() throws IOException {
        var stopped = new ArrayList<Socket>();
        for (int i = 0; i < PLACES; i++) {
            stopped.add(open("POST " + LOANS, "Content-Length: 16000", "1".repeat(4_000), 0));
        }
        await().atMost(Duration.ofSeconds(10)).until(() -> handIn() == 503 || !stopped.add(        // a slow machine has ended the first by now
                open("POST " + LOANS, "Content-Length: 16000", "1".repeat(4_000), 0)));
        for (int i = 0; i < 20; i++) {
            assertThat(get(BOARD).statusCode()).as("reading").isEqualTo(200);
        }

        await().atMost(Duration.ofSeconds(10)).until(() -> handIn() == 200);

        var heard = new ArrayList<String>();
        for (var caller : stopped) {
            heard.add(firstLine(caller));
        }
        assertThat(heard).as("again, not never").contains("HTTP/1.1 408").isSubsetOf("HTTP/1.1 503", "HTTP/1.1 408");
    }

    @Test
    void readersThatStopInTheMiddleOfAnAnswerGiveTheirPlacesBack() throws IOException {
        SERVICES.answer(Services.TITLES, exchange -> {
            if (exchange.getRequestURI().getPath().equals(LARGE)) {
                large(exchange);
            } else {
                Services.json(exchange, 200, "{}");
            }
        });
        for (int i = 0; i < PLACES; i++) {
            open("GET " + LARGE, "Accept: */*", "", 4096);
        }
        await().atMost(Duration.ofSeconds(10)).until(() -> get(BOARD).statusCode() == 503
                || open("GET " + LARGE, "Accept: */*", "", 4096) == null);                         // a slow machine has ended the first by now

        await().atMost(Duration.ofSeconds(12)).until(() -> get(BOARD).statusCode() == 200);
    }

    /** Something always arrives, so nobody is silent; it just never ends. And a page that comes back after a while is welcome. */
    @Test
    void whateverTricklesHasAnEnd(CapturedOutput log) throws Exception {
        var cutOff = new CountDownLatch(1);
        SERVICES.answer(Services.TITLES, exchange -> {
            try {
                large(exchange);
            } catch (IOException e) {
                cutOff.countDown();
                throw e;
            }
        });
        SERVICES.answer(Services.DESKS, exchange -> {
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
            var steady = threads.submit(timed(() -> send(400, 1_000)));
            var reader = threads.submit(timed(() -> {
                var caller = open("GET " + LARGE, "Accept: */*", "", 65_536);
                while (cutOff.getCount() > 0 && !over) {
                    caller.getInputStream().readNBytes(49_152);          // 96 KB/s, and never silent for 5 s: with the system's buffer it can be
                    pause(500);
                }
                return "cut off";
            }));
            var service = threads.submit(timed(() -> firstLine(open("GET " + DEMO, "Accept: */*", "", 0))));
            var back = threads.submit(() -> {
                var page = open("GET /api/meta", "Accept: */*", "", 0);
                assertThat(page.getInputStream().readNBytes(12)).asString(UTF_8).isEqualTo("HTTP/1.1 200");
                pause(8_000);
                page.getOutputStream().write("GET /nothing.txt HTTP/1.1\r\nHost: a\r\nConnection: close\r\n\r\n".getBytes(UTF_8));
                return new String(page.getInputStream().readAllBytes(), UTF_8);
            });

            assertThat(back.get(30, TimeUnit.SECONDS)).as("8 s later on the same connection").contains("HTTP/1.1 404");
            assertEnded(drop.get(60, TimeUnit.SECONDS), "HTTP/1.1 408 not-recorded", 5, 16);
            assertEnded(steady.get(60, TimeUnit.SECONDS), "HTTP/1.1 408 not-recorded", 5, 12);
            assertThat(log.getAll()).as("a slow caller is no outage").doesNotContain("loan-ingest isn't", "broke off", "\tat ");
            assertEnded(service.get(60, TimeUnit.SECONDS), "HTTP/1.1 504", 7, 15);
            assertEnded(reader.get(60, TimeUnit.SECONDS), "cut off", 7, 25);
        } finally {
            hangUp();
            threads.shutdownNow();
        }
        assertThat(log.getAll().lines().filter(line -> line.contains("isn't answering"))).singleElement().asString()
                .contains("desks:demo").doesNotContain("/api/");
        assertThat(log.getAll()).as("nor is a slow reader").doesNotContain("top-titles isn't", "\tat ");
        SERVICES.reset();
        assertThat(get(DEMO).statusCode()).isEqualTo(200);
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

    /** A request of 16 KB, so much of it at a time, until somebody answers. */
    private String send(int bytes, int everyMillis) throws IOException {
        var caller = open("POST " + LOANS, "Content-Length: 16000", "", 0);
        for (int sent = 0; sent < 16_000; sent += bytes) {
            if (caller.getInputStream().available() > 0) {
                return statusAndCode(caller);
            }
            caller.getOutputStream().write(" ".repeat(bytes).getBytes(UTF_8));
            pause(everyMillis);
        }
        return statusAndCode(caller);
    }

    private static String statusAndCode(Socket caller) throws IOException {
        var answer = new StringBuilder();
        for (int next; (next = caller.getInputStream().read()) >= 0; ) {
            answer.append((char) next);
            var code = CODE.matcher(answer);
            if (code.find()) {
                return answer.substring(0, 12) + " " + code.group(1);
            }
        }
        return answer.toString();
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

    private int handIn() {
        return send(request("POST", LOANS).POST(BodyPublishers.ofByteArray(new byte[16_000]))).statusCode();
    }

    private synchronized Socket open(String requestLine, String header, String body, int receiveBuffer) throws IOException {
        var caller = new Socket();
        callers.add(caller);
        if (receiveBuffer > 0) {
            caller.setReceiveBufferSize(receiveBuffer);
        }
        caller.connect(new InetSocketAddress("127.0.0.1", port));
        caller.setSoTimeout(60_000);
        caller.getOutputStream().write((requestLine + " HTTP/1.1\r\nHost: a\r\n" + header + "\r\n\r\n" + body).getBytes(UTF_8));
        return caller;
    }

    /** The status alone. */
    private static String firstLine(Socket caller) throws IOException {
        return new String(caller.getInputStream().readNBytes(12), UTF_8);
    }

    private static void pause(int millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
