package com.engineeringwithspringboot.realtimeupdates.support;

import com.engineeringwithspringboot.realtimeupdates.RealTimeIntegrationTest;
import com.engineeringwithspringboot.realtimeupdates.client.Http;
import com.engineeringwithspringboot.realtimeupdates.client.RoomClient;
import com.engineeringwithspringboot.realtimeupdates.client.Transports;
import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;

/** What every contract needs: the app's address, rooms of its own, clients, and Postgres's view of a room. */
@RealTimeIntegrationTest
public abstract class RoomContractSupport {

    @LocalServerPort
    int port;

    @Autowired
    protected JdbcClient jdbc;

    private static final HttpClient NO_REDIRECTS = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    private final List<RoomClient> clients = new ArrayList<>();

    /** The strategy under test: its {@code ?strategy=} key. */
    protected abstract String strategy();

    protected URI base() {
        return URI.create("http://localhost:" + port);
    }

    protected static long newRoom() {
        return ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    }

    protected Message post(long roomId, String body) {
        return Http.post(base(), strategy(), roomId, "alice", body);
    }

    protected RoomClient subscribe(long roomId) {
        return track(Transports.open(strategy(), roomId, this::base));
    }

    protected <C extends RoomClient> C track(C client) {
        clients.add(client);
        return client;
    }

    /** The room's messages as Postgres has them, in the order a client must see them. */
    protected List<Long> committedIds(long roomId) {
        return jdbc.sql("SELECT id FROM messages WHERE room_id = ? ORDER BY coalesce(seq, id)")
                .param(roomId)
                .query(Long.class)
                .list();
    }

    /** Push connections the app holds for this room. */
    protected int subscribers(URI instance, long roomId) {
        return Integer.parseInt(Http.get(instance.resolve("/rooms/%d/subscribers".formatted(roomId))));
    }

    /**
     * Which instance owns the room, as {@code asked} sees it: its presence without following
     * redirects, where a 307 names the owner. With a fan-out that has no owners, always {@code asked}.
     */
    protected static URI ownerOf(URI asked, long room) {
        try {
            var response = NO_REDIRECTS.send(HttpRequest.newBuilder(asked.resolve("/rooms/%d/presence".formatted(room))).build(),
                    HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() == 200) return asked;
            var location = URI.create(response.headers().firstValue("Location").orElseThrow());
            return URI.create(location.getScheme() + "://" + location.getAuthority());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Waits for a condition, but returns false instead of throwing: the assertion after it explains the failure. */
    protected static boolean eventually(Duration atMost, BooleanSupplier condition) {
        var deadline = Instant.now().plus(atMost);
        while (Instant.now().isBefore(deadline)) {
            if (condition.getAsBoolean()) return true;
            sleep(Duration.ofMillis(20));
        }
        return condition.getAsBoolean();
    }

    /** A short pause after the last expected message, so a late duplicate would show up in the assertion. */
    protected static void settle() {
        sleep(Duration.ofMillis(300));
    }

    protected static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @AfterEach
    protected void closeClients() {
        for (var client : clients) client.close();
        clients.clear();
    }
}
