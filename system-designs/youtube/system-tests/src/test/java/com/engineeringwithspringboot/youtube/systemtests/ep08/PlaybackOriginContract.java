package com.engineeringwithspringboot.youtube.systemtests.ep08;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.youtube.systemtests.support.Media;
import com.engineeringwithspringboot.youtube.systemtests.support.Player;
import com.engineeringwithspringboot.youtube.systemtests.support.Service;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemTest;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.youtube.systemtests.support.Viewer;
import java.util.HashSet;
import org.junit.jupiter.api.Test;

/**
 * Episode 8's contract: however many people watch a video, object storage (the origin) serves each of its files about
 * once. Twenty viewers each ask video-service for the video (each gets their own URLs) and fetch every playlist and
 * segment of every rung. A request reached the origin unless the edge answered it from its cache (X-Cache-Status:
 * HIT). One viewing of a 12 s video is 22 files: the multivariant playlist, 3 media playlists, 18 segments.
 */
public abstract class PlaybackOriginContract extends SystemTest {

    static final int VIEWERS = 20;

    protected abstract String playback();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.VIDEO, "video.playback.mode", playback());
    }

    @Test
    void twentyViewersCostTheOriginOneRequestPerFile() {
        var id = id(uploadAndProcess("Popular", Media.camcorder(12, 2000)));
        var viewer = new Viewer();
        var urls = new HashSet<String>();
        int files = 0;

        for (int i = 0; i < VIEWERS; i++) {
            var playback = api.video(id).get("playback");
            urls.add(playback.get("masterUrl").asString());
            int before = viewer.fetched().size();
            Player.load(playback, viewer);
            files = viewer.fetched().size() - before;
        }

        System.out.printf("%s: %d viewers x %d files, %d distinct playlist URLs, %d requests reached the origin%n",
                playback(), VIEWERS, files, urls.size(), viewer.originRequests());
        assertThat(viewer.originRequests()).as("requests that reached the origin for %d viewers of %d files", VIEWERS,
                files).isLessThanOrEqualTo(files);
    }
}
