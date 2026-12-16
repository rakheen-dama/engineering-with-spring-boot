package com.engineeringwithspringboot.youtube.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.engineeringwithspringboot.youtube.systemtests.support.Infra;
import com.engineeringwithspringboot.youtube.systemtests.support.Media;
import com.engineeringwithspringboot.youtube.systemtests.support.Player;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemTest;
import com.engineeringwithspringboot.youtube.systemtests.support.Viewer;
import org.junit.jupiter.api.Test;

/**
 * Episode 1: the high-level design, end to end. A client uploads a camcorder file straight to storage in parts;
 * storage announces it; processing-service's workflow splits it, transcodes every segment into every rung and
 * writes the HLS playlists; video-service marks it READY; a viewer streams every rung through the edge.
 */
class BaselineTest extends SystemTest {

    @Test
    void anUploadedVideoBecomesAStreamableLadder() {
        var file = Media.camcorder(12, 2000);

        var video = uploadAndProcess("Baseline", file);

        var playback = video.get("playback");
        assertThat(playback.get("kind").asString()).isEqualTo("abr");
        assertThat(playback.get("masterUrl").asString()).startsWith(Infra.edge() + "/v/");
        var offer = Player.load(playback, new Viewer());
        assertThat(offer.streams()).extracting(Player.Stream::name).containsExactly("360p", "240p", "144p");
        for (var stream : offer.streams()) {
            double seconds = stream.pieces().stream().mapToDouble(Player.Piece::seconds).sum();
            assertThat(seconds).as(stream.name() + "'s playlist covers the whole video").isCloseTo(12.0, within(0.5));
        }
        // What was published is H.264 + AAC at each rung's size (ffprobe reads the segment the edge serves).
        var segment = Media.probe(playback.get("masterUrl").asString().replace("master.m3u8", "360p/0000.ts"));
        assertThat(Media.codec(segment, "video")).isEqualTo("h264");
        assertThat(Media.codec(segment, "audio")).isEqualTo("aac");
        assertThat(Media.stream(segment, "video").get("height").asInt()).isEqualTo(360);
    }

    @Test
    void theEdgeRefusesAMissingOrForgedToken() {
        var video = uploadAndProcess("Tokens", Media.camcorder(12, 2000));
        var master = video.get("playback").get("masterUrl").asString();
        var viewer = new Viewer();

        var forged = master.replaceFirst("/v/[^/]+/", "/v/AAAAAAAAAAAAAAAAAAAAAA/");
        var noToken = Infra.edge() + "/" + master.substring(master.indexOf("/v/") + 3).split("/", 3)[2];

        assertThat(viewer.get(master).status()).isEqualTo(200);
        assertThat(viewer.get(forged).status()).isEqualTo(403);
        assertThat(viewer.get(noToken).status()).isEqualTo(404);
    }
}
