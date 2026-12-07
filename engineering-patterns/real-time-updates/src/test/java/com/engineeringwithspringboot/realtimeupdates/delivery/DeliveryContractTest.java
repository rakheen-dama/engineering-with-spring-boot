package com.engineeringwithspringboot.realtimeupdates.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.realtimeupdates.client.RoomClient;
import com.engineeringwithspringboot.realtimeupdates.messages.CommitGate;
import com.engineeringwithspringboot.realtimeupdates.support.RoomContractSupport;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Correctness, for every transport: each subscriber receives every committed message of its room,
 * once, in the room's order. Judged against Postgres, not against what the server said it sent.
 */
public abstract class DeliveryContractTest extends RoomContractSupport {

    @Autowired
    CommitGate gate;

    /**
     * Writer A takes the first id and stops just before committing (the {@link CommitGate} knob).
     * Writer B takes the next id and tries to commit. A client looks in between. Then A commits.
     */
    @Test
    void aMessageThatCommitsLateIsStillDelivered() throws Exception {
        long room = newRoom();
        var client = subscribe(room);
        client.awaitConnected();

        String slow = "slow-" + room, fast = "fast-" + room;
        var hold = gate.holdBeforeCommit(slow);
        try (var writers = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = writers.submit(() -> post(room, slow));
            hold.awaitReached(); // A has its id (from episode 2: and the room's row lock), not yet committed
            var b = writers.submit(() -> post(room, fast));
            // poll-naive: B commits and the client's cursor moves past A's id.
            // From episode 2: B waits for A's lock, so there is nothing to see yet.
            eventually(Duration.ofSeconds(3), () -> client.has(fast));
            hold.release();
            a.get();
            b.get();
        }

        var committed = committedIds(room);
        eventually(Duration.ofSeconds(5), () -> client.receivedIds().equals(committed));
        settle();
        assertThat(client.receivedIds())
                .as("messages received, in order (Postgres has %s: %s first, then %s)", committed, slow, fast)
                .containsExactlyElementsOf(committed);
    }

    /** 4 writers post 100 messages at once across 3 rooms, each watched by 4 subscribers. */
    @Test
    void everySubscriberGetsEveryMessageOnceAndInOrder() throws Exception {
        var rooms = List.of(newRoom(), newRoom(), newRoom());
        var clients = new ArrayList<RoomClient>();
        for (long room : rooms) for (int i = 0; i < 4; i++) clients.add(subscribe(room));
        for (var client : clients) client.awaitConnected();

        var go = new CountDownLatch(1);
        try (var writers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int w = 0; w < 4; w++) {
                int writer = w;
                writers.submit(() -> {
                    go.await();
                    for (int i = 0; i < 25; i++) post(rooms.get((writer + i) % rooms.size()), "w%d-%d".formatted(writer, i));
                    return null;
                });
            }
            go.countDown();
        }

        for (var client : clients) {
            var committed = committedIds(client.roomId());
            eventually(Duration.ofSeconds(10), () -> client.receivedIds().size() >= committed.size());
        }
        settle();
        var softly = new SoftAssertions();
        for (var client : clients) {
            var committed = committedIds(client.roomId());
            softly.assertThat(client.receivedIds())
                    .as("room %d: received vs committed", client.roomId())
                    .containsExactlyElementsOf(committed);
        }
        softly.assertAll();
    }
}
