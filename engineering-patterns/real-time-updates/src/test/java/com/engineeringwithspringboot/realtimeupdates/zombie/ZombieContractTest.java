package com.engineeringwithspringboot.realtimeupdates.zombie;

import com.engineeringwithspringboot.realtimeupdates.client.ZombieSocket;
import com.engineeringwithspringboot.realtimeupdates.support.RoomContractSupport;
import java.time.Duration;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

/**
 * Zombie connections: one healthy client and one that went silent without closing (see
 * {@link ZombieSocket}). Within 5 s the server must stop counting the zombie, and must not drop
 * the healthy client while doing so.
 */
public abstract class ZombieContractTest extends RoomContractSupport {

    @Test
    void aClientThatStopsAnsweringIsDropped() throws Exception {
        long room = newRoom();
        var healthy = subscribe(room);
        healthy.awaitConnected();

        try (var _ = ZombieSocket.open(base(), strategy(), room)) {
            eventually(Duration.ofSeconds(5), () -> subscribers(base(), room) == 2);
            var softly = new SoftAssertions();
            softly.assertThat(subscribers(base(), room)).as("connections registered before the zombie goes quiet").isEqualTo(2);

            eventually(Duration.ofSeconds(5), () -> subscribers(base(), room) == 1);
            softly.assertThat(subscribers(base(), room))
                    .as("connections the server still sends to, 5 s after one of them went silent")
                    .isEqualTo(1);

            post(room, "still-here-" + room);
            eventually(Duration.ofSeconds(5), () -> healthy.has("still-here-" + room));
            softly.assertThat(healthy.has("still-here-" + room)).as("the healthy client still receives").isTrue();
            softly.assertThat(healthy.serverEndedConnections()).as("times the server dropped the healthy client").isZero();
            softly.assertAll();
        }
    }
}
