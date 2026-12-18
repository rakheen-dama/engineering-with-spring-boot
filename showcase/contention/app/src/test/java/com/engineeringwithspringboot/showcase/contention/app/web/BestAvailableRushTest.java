package com.engineeringwithspringboot.showcase.contention.app.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.contention.app.FrontrowTest;
import com.engineeringwithspringboot.showcase.contention.app.events.Events;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.CannotCreateTransactionException;

/**
 * QA 2026-12-18 M1: best-available requests take turns on one event's seats, and each waited for its turn holding a
 * connection. A rush of them took the whole pool, so everything else was told that the database was unavailable.
 * Here one locked seat makes all of them wait: the rest of the app must not notice, and they are told "busy".
 */
@FrontrowTest
class BestAvailableRushTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @LocalServerPort
    int port;
    @LocalManagementPort
    int managementPort;
    @Autowired
    Events events;
    @Autowired
    DataSource dataSource;
    @Autowired
    ApiErrors errors;

    @Test
    void aRushForTheBestSeatsLeavesConnectionsForEverybodyElse() throws Exception {
        long rush = events.create("rush", 5, 10, 0).id();
        long quiet = events.create("quiet", 5, 10, 0).id();
        var answers = new ArrayList<CompletableFuture<HttpResponse<String>>>();
        try (var blocker = dataSource.getConnection()) {
            blocker.setAutoCommit(false);
            try (var lock = blocker.prepareStatement("SELECT id FROM seats WHERE event_id = ? AND row_index = 1 AND seat_number = 1 FOR UPDATE")) {
                lock.setLong(1, rush);
                lock.executeQuery();
            }
            for (int i = 0; i < 60; i++) {
                answers.add(HTTP.sendAsync(HttpRequest.newBuilder(uri("/api/events/" + rush + "/holds"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"buyer\":\"rush-" + i + "\",\"bestAvailable\":2}"))
                        .build(), HttpResponse.BodyHandlers.ofString()));
            }
            Thread.sleep(500);      // all 60 have arrived and wait, for a connection or for the seat
            long started = System.nanoTime();
            var other = HTTP.send(HttpRequest.newBuilder(uri("/api/events/" + quiet)).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(other.statusCode()).as(other.body()).isEqualTo(200);
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(1));
            CompletableFuture.allOf(answers.toArray(CompletableFuture[]::new)).join();
            blocker.rollback();
        }
        assertThat(answers).allSatisfy(answer -> {
            assertThat(answer.join().statusCode()).isEqualTo(503);
            assertThat(answer.join().body()).contains("\"code\":\"busy\"");
            assertThat(answer.join().headers().firstValue("Retry-After")).isPresent();
        });
    }

    /** Whatever else fills the pool: the answer is "busy", not "the database is unavailable", and readiness stays UP. */
    @Test
    void aFullPoolIsBusyAndStillReady() throws Exception {
        long event = events.create("full pool", 1, 2, 0).id();
        var taken = new ArrayList<Connection>();
        try {
            for (int i = 0; i < 20; i++) {
                taken.add(dataSource.getConnection());
            }
            var waiting = HTTP.sendAsync(HttpRequest.newBuilder(uri("/api/events/" + event)).build(), HttpResponse.BodyHandlers.ofString());
            var ready = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + managementPort + "/actuator/health/readiness"))
                    .timeout(Duration.ofSeconds(1)).build();
            assertThat(HTTP.send(ready, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
            assertThat(waiting.join().statusCode()).isEqualTo(503);
            assertThat(waiting.join().body()).contains("\"code\":\"busy\"");
        } finally {
            for (var connection : taken) {
                connection.close();
            }
        }
    }

    /**
     * k3d 2026-12-18: under load a connection on its way from one request to the next counts as idle for a moment, and
     * 72 buyers were told that a healthy database was unavailable. An idle connection says nothing about the database.
     */
    @Test
    void waitingInVainWhileTheDatabaseIsFineIsBusyWhateverIsIdle() {
        var timedOut = new CannotCreateTransactionException("no connection", new SQLTransientConnectionException("timed out"));

        var answer = errors.database(timedOut, new MockHttpServletRequest());

        assertThat(answer.getBody().getProperties()).containsEntry("code", "busy");
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }
}
