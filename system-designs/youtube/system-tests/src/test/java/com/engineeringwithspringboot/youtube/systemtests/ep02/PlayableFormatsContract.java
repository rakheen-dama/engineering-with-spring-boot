package com.engineeringwithspringboot.youtube.systemtests.ep02;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.youtube.systemtests.support.Media;
import com.engineeringwithspringboot.youtube.systemtests.support.Service;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemTest;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemUnderTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Episode 2's contract: every device a viewer might watch on finds a stream it can play. The upload is a camcorder
 * file (MPEG-4 Part 2 and MP3 in AVI), as people really upload; the devices take H.264 + AAC in MPEG-TS (HLS) or
 * MP4, each up to a size and a bit rate. What was published is read with ffprobe, not taken from the metadata.
 */
public abstract class PlayableFormatsContract extends SystemTest {

    /** A device: the containers and codecs it plays, the tallest picture and the highest bit rate it can take. */
    record Device(String name, Set<String> containers, int maxHeight, long maxBitsPerSecond) {
    }

    private static final Set<String> TS_OR_MP4 = Set.of("mpegts", "mov,mp4,m4a,3gp,3g2,mj2");

    static final List<Device> DEVICES = List.of(
            new Device("desktop browser (MSE)", TS_OR_MP4, 1080, Long.MAX_VALUE),
            new Device("smart TV", TS_OR_MP4, 720, Long.MAX_VALUE),
            new Device("phone on a 3G connection", TS_OR_MP4, 240, 600_000));

    protected abstract String output();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.PROCESSING, "processing.output", output());
    }

    @Test
    void everyDeviceFindsAStreamItCanPlay() {
        var video = uploadAndProcess("Formats", Media.camcorder(12, 2000));

        var streams = new java.util.LinkedHashSet<String>();
        var unplayable = new ArrayList<String>();
        for (var device : DEVICES) {
            boolean plays = false;
            for (var variant : video.get("playback").withArray("variants")) {
                var probe = Media.probe(firstMediaUrl(variant));
                streams.add(describe(variant, probe));
                plays |= playable(device, variant, probe);
            }
            if (!plays) {
                unplayable.add(device.name());
            }
        }
        assertThat(unplayable).as("devices with no stream they can play, among %s", streams).isEmpty();
    }

    private static boolean playable(Device device, JsonNode variant, JsonNode probe) {
        var video = Media.stream(probe, "video");
        long bitrate = variant.get("bandwidth").asLong();
        if (bitrate == 0) {
            bitrate = probe.path("format").path("bit_rate").asLong(Long.MAX_VALUE);
        }
        return device.containers().contains(probe.path("format").path("format_name").asString())
                && "h264".equals(Media.codec(probe, "video"))
                && "aac".equals(Media.codec(probe, "audio"))
                && video.get("height").asInt() <= device.maxHeight()
                && bitrate <= device.maxBitsPerSecond();
    }

    /** A whole file's URL, or an HLS stream's first segment (its playlist names it). */
    private static String firstMediaUrl(JsonNode variant) {
        var url = variant.get("url").asString();
        if (!variant.get("container").asString().equals("hls")) {
            return url;
        }
        return url.replace("index.m3u8", "0000.ts");
    }

    private static String describe(JsonNode variant, JsonNode probe) {
        return "%s: %s %s/%s %sp".formatted(variant.get("name").asString(),
                probe.path("format").path("format_name").asString(), Media.codec(probe, "video"),
                Media.codec(probe, "audio"), Media.stream(probe, "video").get("height").asInt());
    }
}
