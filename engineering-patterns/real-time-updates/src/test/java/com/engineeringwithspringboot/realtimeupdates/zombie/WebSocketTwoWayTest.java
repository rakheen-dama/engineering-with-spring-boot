package com.engineeringwithspringboot.realtimeupdates.zombie;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.realtimeupdates.client.SocketClient;
import com.engineeringwithspringboot.realtimeupdates.support.RoomContractSupport;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Episode 5: what WebSockets add over SSE. A client posts over its own socket and gets an ack with the seq. */
class WebSocketTwoWayTest extends RoomContractSupport {

    @Override
    protected String strategy() {
        return "websocket";
    }

    @Test
    void aMessageSentOverTheSocketIsStoredAcknowledgedAndFannedOut() throws Exception {
        long room = newRoom();
        var sender = (SocketClient) subscribe(room);
        var reader = subscribe(room);
        sender.awaitConnected();
        reader.awaitConnected();

        long seq = sender.send("bob", "hello-" + room).get(5, TimeUnit.SECONDS);

        eventually(Duration.ofSeconds(5), () -> reader.has("hello-" + room));
        assertThat(seq).as("acknowledged seq").isEqualTo(1);
        assertThat(committedIds(room)).as("stored in Postgres").hasSize(1);
        assertThat(reader.receivedIds()).as("the other client got it").isEqualTo(committedIds(room));
    }
}
