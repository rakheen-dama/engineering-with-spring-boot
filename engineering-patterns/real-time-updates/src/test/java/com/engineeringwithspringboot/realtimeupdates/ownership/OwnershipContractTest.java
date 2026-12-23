package com.engineeringwithspringboot.realtimeupdates.ownership;

import com.engineeringwithspringboot.realtimeupdates.client.Http;
import com.engineeringwithspringboot.realtimeupdates.client.RoomClient;
import com.engineeringwithspringboot.realtimeupdates.client.SseClient;
import com.engineeringwithspringboot.realtimeupdates.support.AppInstance;
import com.engineeringwithspringboot.realtimeupdates.support.RoomContractSupport;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import tools.jackson.core.type.TypeReference;

/**
 * Per-room state on several instances. Rules:
 * <ol>
 *   <li><b>Presence is whole</b>: 3 instances, 30 rooms, 3 users per room, each user connecting to
 *       a different instance. Asking any instance for a room's presence returns all 3 users.</li>
 *   <li><b>Scaling out is safe</b>: 3 instances, 200 rooms with one client each, messages flowing.
 *       A 4th instance starts. The server cuts the connections of exactly the rooms whose owner
 *       changed, and once things settle every client has every message.</li>
 * </ol>
 * How many rooms change owner is {@link PlacementContractTest}'s question. It can't be asked here:
 * the hash covers the instances' addresses, whose ports are random, so the share differs per run.
 */
public abstract class OwnershipContractTest extends RoomContractSupport {

    /**
     * Only a change of owner may end a stream here. On a starved machine a run can outlast the 60 s
     * stream timeout, and a heartbeat can come later than the test profile's 1 s membership ttl
     * (every instance shares this JVM); either would cut connections that nothing moved.
     */
    private static final String[] ONLY_MOVES_END_STREAMS = {"realtime.sse-timeout=10m", "realtime.membership.ttl=1m"};

    @Autowired
    ApplicationContext shared;

    private final List<AppInstance> instances = new CopyOnWriteArrayList<>();
    private final AtomicInteger roundRobin = new AtomicInteger();

    /** Hop 2 under test: the value of {@code realtime.fanout}. */
    protected abstract String fanout();

    @Override
    protected String strategy() {
        return "sse";
    }

    @BeforeEach
    void startThreeInstances() {
        for (int i = 0; i < 3; i++) instances.add(startInstance());
        awaitMembers(3);
    }

    @AfterEach
    void stopInstances() {
        closeClients(); // first, or they reconnect to the instances being stopped
        instances.forEach(AppInstance::close);
    }

    @Test
    void presenceShowsEveryoneInTheRoom() throws Exception {
        var rooms = new ArrayList<Long>();
        var clients = new ArrayList<RoomClient>();
        for (int r = 0; r < 30; r++) {
            long room = newRoom();
            rooms.add(room);
            for (int u = 0; u < 3; u++) {
                URI on = instances.get(u).base();
                clients.add(client(room, () -> on, "user" + u));
            }
        }
        for (var client : clients) client.awaitConnected();

        var softly = new SoftAssertions();
        for (int r = 0; r < rooms.size(); r++) {
            long room = rooms.get(r);
            var askAt = instances.get(r % instances.size()).base();
            eventually(Duration.ofSeconds(3), () -> presence(askAt, room).size() == 3);
            softly.assertThat(presence(askAt, room)).as("presence of room %d, asked at %s", room, askAt)
                    .containsExactlyInAnyOrder("user0", "user1", "user2");
        }
        softly.assertAll();
    }

    @Test
    void scalingOutCutsOnlyTheRoomsThatMovedAndLosesNothing() throws Exception {
        var clients = new ArrayList<RoomClient>();
        for (int r = 0; r < 200; r++) clients.add(client(newRoom(), this::anyInstance, "user"));
        for (var client : clients) client.awaitConnected();
        var ownersBefore = owners(clients);

        var stop = new AtomicBoolean();
        var posting = Thread.ofVirtual().start(() -> {
            while (!stop.get()) {
                var room = clients.get(ThreadLocalRandom.current().nextInt(clients.size())).roomId();
                try {
                    Http.post(anyInstance(), strategy(), room, "alice", "during-" + System.nanoTime());
                } catch (RuntimeException ignored) {
                    // an instance in the middle of starting; the next post goes elsewhere
                }
                sleep(Duration.ofMillis(10));
            }
        });

        instances.add(startInstance()); // scale out: 3 -> 4
        awaitMembers(4);
        awaitQuiet(clients);
        stop.set(true);
        posting.join();

        // One more message per room, after the move: it also fills any gap a stale forward left.
        for (var client : clients) Http.post(anyInstance(), strategy(), client.roomId(), "alice", "settled-" + client.roomId());

        var softly = new SoftAssertions();
        var ownersAfter = owners(clients);
        var moved = ownersBefore.keySet().stream()
                .filter(room -> !ownersBefore.get(room).equals(ownersAfter.get(room))).collect(Collectors.toSet());
        System.out.printf("[%s] rooms moved by scaling 3 -> 4: %d of %d%n", fanout(), moved.size(), clients.size());
        eventually(Duration.ofSeconds(10), () -> cutRooms(clients).equals(moved));
        for (var client : clients) {
            var committed = committedIds(client.roomId());
            eventually(Duration.ofSeconds(10), () -> client.receivedIds().size() >= committed.size());
        }
        settle();
        for (var client : clients) {
            var committed = committedIds(client.roomId());
            softly.assertThat(client.receivedIds()).as("room %d: received vs committed", client.roomId()).isEqualTo(committed);
        }
        // Last, so that a late cut counts too.
        softly.assertThat(cutRooms(clients)).as("rooms whose connection was cut, against rooms whose owner changed")
                .containsExactlyInAnyOrderElementsOf(moved);
        softly.assertAll();
    }

    private AppInstance startInstance() {
        return AppInstance.start(shared, fanout(), ONLY_MOVES_END_STREAMS);
    }

    /** Each client's room and its owner, as the first instance sees it. */
    private Map<Long, URI> owners(List<RoomClient> clients) {
        var asked = instances.get(0).base();
        return clients.stream().collect(Collectors.toMap(RoomClient::roomId, c -> ownerOf(asked, c.roomId())));
    }

    private static Set<Long> cutRooms(List<RoomClient> clients) {
        return clients.stream().filter(c -> c.serverEndedConnections() > 0).map(RoomClient::roomId).collect(Collectors.toSet());
    }

    /** The load balancer: round robin over the instances that are up. */
    private URI anyInstance() {
        return instances.get(Math.floorMod(roundRobin.getAndIncrement(), instances.size())).base();
    }

    private RoomClient client(long room, Supplier<URI> base, String user) {
        return track(new SseClient(base, strategy(), room, user)).start();
    }

    private static Set<String> presence(URI instance, long room) {
        return Http.JSON.readValue(Http.get(instance.resolve("/rooms/%d/presence".formatted(room))), new TypeReference<Set<String>>() {});
    }

    /** Every instance sees {@code n} members (owner-routed fan-outs only; pub/sub has no membership). */
    private void awaitMembers(int n) {
        if (fanout().equals("pubsub")) return;
        boolean agreed = eventually(Duration.ofSeconds(10), () -> instances.stream()
                .allMatch(i -> Http.JSON.readValue(Http.get(i.base().resolve("/internal/members")), List.class).size() == n));
        if (!agreed) throw new IllegalStateException("instances never agreed on " + n + " members");
    }

    /** Waits until no client has been cut off for a full second. */
    private static void awaitQuiet(List<RoomClient> clients) {
        int last = -1;
        for (int i = 0; i < 30; i++) {
            int ended = clients.stream().mapToInt(RoomClient::serverEndedConnections).sum();
            if (ended == last) return;
            last = ended;
            sleep(Duration.ofSeconds(1));
        }
    }
}
