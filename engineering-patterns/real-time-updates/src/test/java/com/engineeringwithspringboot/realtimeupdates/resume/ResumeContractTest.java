package com.engineeringwithspringboot.realtimeupdates.resume;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.realtimeupdates.support.RoomContractSupport;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Reconnection: a client receives 5 messages, loses its connection, 5 more are posted, it comes
 * back. It must end up with all 11 (one more after it is back), each once, in order.
 */
public abstract class ResumeContractTest extends RoomContractSupport {

    @Test
    void aClientThatReconnectsGetsWhatItMissed() throws Exception {
        long room = newRoom();
        var client = subscribe(room);
        client.awaitConnected();
        if (!strategy().startsWith("poll")) eventually(Duration.ofSeconds(5), () -> subscribers(base(), room) >= 1);

        for (int i = 0; i < 5; i++) post(room, "before-%d-%d".formatted(room, i));
        eventually(Duration.ofSeconds(5), () -> client.received().size() == 5);

        client.disconnect();
        for (int i = 0; i < 5; i++) post(room, "while-away-%d-%d".formatted(room, i));
        client.reconnect();
        client.awaitConnections(2);
        post(room, "back-%d".formatted(room));

        var committed = committedIds(room);
        eventually(Duration.ofSeconds(5), () -> client.receivedIds().size() >= committed.size());
        settle();
        assertThat(client.receivedIds())
                .as("received vs committed (5 before, 5 while away, 1 after)")
                .containsExactlyElementsOf(committed);
    }
}
