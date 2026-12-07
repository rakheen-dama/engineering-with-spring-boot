package com.engineeringwithspringboot.realtimeupdates.ownership;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.realtimeupdates.client.Http;
import com.engineeringwithspringboot.realtimeupdates.client.RoomClient;
import com.engineeringwithspringboot.realtimeupdates.client.Transports;
import com.engineeringwithspringboot.realtimeupdates.support.AppInstance;
import com.engineeringwithspringboot.realtimeupdates.support.RoomContractSupport;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/**
 * Episode 7, the other transports. Under {@code ring}, only a room's owner is pushed its messages,
 * so a connection that waits for pushes must end up on the owner:
 * <ul>
 *   <li>a long poll is plain HTTP: it follows the same 307 as a stream;</li>
 *   <li>a WebSocket can't follow a 307 during the handshake, so the instance closes it with code
 *       4307 and the owner's address, and the client reconnects there.</li>
 * </ul>
 * 10 rooms, every client connecting to instance 0 (which owns only some of them), messages
 * posted to instance 1. Every client must get its room's messages within 2 s, well under the
 * 25 s long-poll timeout, and every socket must be held by its room's owner.
 */
class RingRedirectTest extends RoomContractSupport {

    static final int ROOMS = 10;

    @Autowired
    ApplicationContext shared;

    private final List<AppInstance> instances = new ArrayList<>();
    private String strategy = "websocket";

    @Override
    protected String strategy() {
        return strategy;
    }

    @BeforeEach
    void startThreeRingInstances() {
        for (int i = 0; i < 3; i++) instances.add(AppInstance.start(shared, "ring"));
        boolean agreed = eventually(Duration.ofSeconds(10), () -> instances.stream()
                .allMatch(i -> Http.JSON.readValue(Http.get(i.base().resolve("/internal/members")), List.class).size() == 3));
        if (!agreed) throw new IllegalStateException("instances never agreed on 3 members");
    }

    @AfterEach
    void stopInstances() {
        closeClients(); // first, or they reconnect to the instances being stopped
        instances.forEach(AppInstance::close);
    }

    @Test
    void aLongPollOnTheWrongInstanceIsRedirectedToTheOwner() throws Exception {
        strategy = "long-poll";
        var clients = connectEveryRoomTo(instances.get(0));
        // A long poll subscribes when it arrives; give the redirected ones time to reach the owner.
        sleep(Duration.ofMillis(500));
        assertMessagesArriveQuickly(clients);
    }

    @Test
    void aWebSocketOnTheWrongInstanceIsSentToTheOwner() throws Exception {
        strategy = "websocket";
        var clients = connectEveryRoomTo(instances.get(0));
        var softly = new SoftAssertions();
        for (var client : clients) {
            long room = client.roomId();
            var owner = ownerOf(room);
            eventually(Duration.ofSeconds(5), () -> subscribers(owner, room) == 1);
            for (var instance : instances) {
                softly.assertThat(subscribers(instance.base(), room))
                        .as("sockets for room %d held by %s (owner %s)", room, instance.base(), owner)
                        .isEqualTo(instance.base().equals(owner) ? 1 : 0);
            }
        }
        softly.assertAll();
        assertMessagesArriveQuickly(clients);
    }

    /**
     * One client per room, all pointed at {@code instance}. The first room is drawn until another
     * instance owns it, so the test always has at least one client on the wrong instance.
     */
    private List<RoomClient> connectEveryRoomTo(AppInstance instance) throws InterruptedException {
        var clients = new ArrayList<RoomClient>();
        URI on = instance.base();
        long misplacedRoom = newRoom();
        while (ownerOf(misplacedRoom).equals(on)) misplacedRoom = newRoom();
        clients.add(track(Transports.open(strategy, misplacedRoom, () -> on)));
        for (int r = 1; r < ROOMS; r++) clients.add(track(Transports.open(strategy, newRoom(), () -> on)));
        for (var client : clients) client.awaitConnected();
        long misplaced = clients.stream().filter(c -> !ownerOf(c.roomId()).equals(on)).count();
        assertThat(misplaced).as("rooms whose client started on an instance that doesn't own them").isPositive();
        return clients;
    }

    private void assertMessagesArriveQuickly(List<RoomClient> clients) {
        for (var client : clients) {
            for (int i = 0; i < 3; i++) Http.post(instances.get(1).base(), strategy, client.roomId(), "alice", "m%d-%d".formatted(client.roomId(), i));
        }
        boolean inTime = eventually(Duration.ofSeconds(2), () -> clients.stream().allMatch(c -> c.received().size() >= 3));
        assertThat(inTime).as("every client had its 3 messages within 2 s").isTrue();
        settle(); // then look again: a late duplicate or a reorder would show below
        var softly = new SoftAssertions();
        for (var client : clients) {
            softly.assertThat(client.receivedIds())
                    .as("room %d (owner %s): received vs committed", client.roomId(), ownerOf(client.roomId()))
                    .isEqualTo(committedIds(client.roomId()));
        }
        softly.assertAll();
    }

    private static final HttpClient NO_REDIRECTS = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    /** Asks instance 0 for the room's presence without following redirects: 307 names the owner. */
    private URI ownerOf(long room) {
        var first = instances.get(0).base();
        try {
            var response = NO_REDIRECTS.send(HttpRequest.newBuilder(first.resolve("/rooms/%d/presence".formatted(room))).build(),
                    HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() == 200) return first;
            var location = URI.create(response.headers().firstValue("Location").orElseThrow());
            return URI.create(location.getScheme() + "://" + location.getAuthority());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
