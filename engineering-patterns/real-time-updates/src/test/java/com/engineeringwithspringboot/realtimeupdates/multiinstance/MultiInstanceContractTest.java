package com.engineeringwithspringboot.realtimeupdates.multiinstance;

import com.engineeringwithspringboot.realtimeupdates.client.Http;
import com.engineeringwithspringboot.realtimeupdates.client.RoomClient;
import com.engineeringwithspringboot.realtimeupdates.client.SseClient;
import com.engineeringwithspringboot.realtimeupdates.support.AppInstance;
import com.engineeringwithspringboot.realtimeupdates.support.RoomContractSupport;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/**
 * Two instances, A and B, behind one (imaginary) load balancer. A room has two SSE clients on
 * each. Rules:
 * <ol>
 *   <li>10 messages posted to A reach all four clients, B's included, within 5 s;</li>
 *   <li>B is shut down (a deploy). Its clients reconnect to A with Last-Event-ID while 10 more
 *       are posted. Every client ends with all 20, each once, in order.</li>
 * </ol>
 */
public abstract class MultiInstanceContractTest extends RoomContractSupport {

    @Autowired
    ApplicationContext shared;

    private AppInstance a;
    private AppInstance b;

    /** Hop 2 under test: the value of {@code realtime.fanout}. */
    protected abstract String fanout();

    @Override
    protected String strategy() {
        return "sse";
    }

    @BeforeEach
    void startInstances() {
        a = AppInstance.start(shared, fanout());
        b = AppInstance.start(shared, fanout());
    }

    @AfterEach
    void stopInstances() {
        closeClients(); // first, or they reconnect to the instances being stopped
        a.close();
        b.close();
    }

    @Test
    void everyClientGetsEveryMessageWhicheverInstanceItIsOn() throws Exception {
        long room = newRoom();
        URI onA = a.base();
        var clientsOnA = List.of(sseClient(room, () -> onA), sseClient(room, () -> onA));
        var clientsOnB = List.of(sseClient(room, this::bThenA), sseClient(room, this::bThenA));
        for (var c : clientsOnA) c.awaitConnected();
        for (var c : clientsOnB) c.awaitConnected();

        for (int i = 0; i < 10; i++) Http.post(a.base(), strategy(), room, "alice", "first-%d-%d".formatted(room, i));
        var firstTen = committedIds(room);
        // Every client hears through the fanout, A's included: wait for all four, not just B's, before asserting.
        eventually(Duration.ofSeconds(5), () -> clientsOnB.stream().allMatch(c -> c.receivedIds().size() >= firstTen.size())
                && clientsOnA.stream().allMatch(c -> c.receivedIds().size() >= firstTen.size()));
        settle();

        var softly = new SoftAssertions();
        for (var c : clientsOnA) softly.assertThat(c.receivedIds()).as("client on A, posted on A").isEqualTo(firstTen);
        for (var c : clientsOnB) softly.assertThat(c.receivedIds()).as("client on B, posted on A").isEqualTo(firstTen);

        b.close(); // a deploy: B ends its streams on the way down, its clients come back on A
        for (int i = 0; i < 10; i++) Http.post(a.base(), strategy(), room, "alice", "second-%d-%d".formatted(room, i));
        var all = committedIds(room);
        eventually(Duration.ofSeconds(10), () -> clientsOnB.stream().allMatch(c -> c.receivedIds().size() >= all.size())
                && clientsOnA.stream().allMatch(c -> c.receivedIds().size() >= all.size()));
        settle();
        for (var c : clientsOnA) softly.assertThat(c.receivedIds()).as("client on A, after B went away").isEqualTo(all);
        for (var c : clientsOnB) softly.assertThat(c.receivedIds()).as("client moved from B to A").isEqualTo(all);
        softly.assertAll();
    }

    /** The load balancer: B while it is up, A once it is gone. */
    private URI bThenA() {
        return b.running() ? b.base() : a.base();
    }

    private RoomClient sseClient(long room, java.util.function.Supplier<URI> base) {
        return track(new SseClient(base, strategy(), room, "")).start();
    }
}
