package com.engineeringwithspringboot.youtube.systemtests.ep03;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.youtube.systemtests.support.Media;
import com.engineeringwithspringboot.youtube.systemtests.support.Player;
import com.engineeringwithspringboot.youtube.systemtests.support.Player.Network;
import com.engineeringwithspringboot.youtube.systemtests.support.Service;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemTest;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.youtube.systemtests.support.Viewer;
import org.junit.jupiter.api.Test;

/**
 * Episode 3's contract: a viewer starts quickly and never stalls, even when the network gets worse mid-video. The
 * {@link Player} plays the real published files over a stated network: 4 Mbit/s, then from 2 s in, 500 kbit/s (a
 * phone leaving Wi-Fi), enough for the lowest rung and not for the top one. The drop comes early because the test
 * video is short (40 s) and a player buffers up to 30 s ahead: what follows the drop must outlast the buffer, as any
 * lasting drop does in a ten-minute video. Startup: no more than the playlists and one 2 s piece before the first
 * frame. No stall: the buffer never runs dry.
 */
public abstract class StreamingContract extends SystemTest {

    static final Network WIFI_THEN_CELLULAR = new Network(4_000_000, 2, 500_000);

    protected abstract String output();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.PROCESSING, "processing.output", output());
    }

    @Test
    void startsWithinOnePieceAndNeverStallsWhenBandwidthDrops() {
        var video = uploadAndProcess("Streaming", Media.camcorder(40, 2000));
        var offer = Player.load(video.get("playback"), new Viewer());

        var result = Player.play(offer, WIFI_THEN_CELLULAR);

        var first = offer.streams().stream().filter(s -> s.name().equals(result.played().getFirst())).findFirst()
                .orElseThrow();
        long onePiece = offer.masterBytes() + first.playlistBytes() + first.pieces().getFirst().bytes();
        System.out.printf("%s: startup %d bytes (%.1f s), %d stalls (%.1f s frozen), played %s%n", output(),
                result.startupBytes(), result.startupSeconds(), result.stalls(), result.stalledSeconds(),
                result.played());
        assertThat(result.startupBytes()).as("bytes before the first frame").isLessThanOrEqualTo(onePiece);
        assertThat(result.stalls())
                .as("stalls after the drop to 500 kbit/s (%.1f s frozen); played %s", result.stalledSeconds(),
                        result.played())
                .isZero();
    }
}
