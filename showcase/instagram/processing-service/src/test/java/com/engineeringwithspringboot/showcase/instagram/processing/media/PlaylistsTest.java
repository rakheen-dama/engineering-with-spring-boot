package com.engineeringwithspringboot.showcase.instagram.processing.media;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

/** docs-media.md, "Published files". */
class PlaylistsTest {

    @Test
    void oneQuality() {
        var rate = Ratio.parse("24000/1001");
        var times = LongStream.range(0, 240).map(i -> Math.round(i * 1001 / 24000.0 * 1e6)).toArray();
        assertThat(Playlists.quality(Cut.of(times, new long[] {0}, Ratio.parse("10.01"), rate))).isEqualTo("""
                #EXTM3U
                #EXT-X-VERSION:7
                #EXT-X-TARGETDURATION:4
                #EXT-X-MEDIA-SEQUENCE:0
                #EXT-X-PLAYLIST-TYPE:VOD
                #EXT-X-INDEPENDENT-SEGMENTS
                #EXT-X-MAP:URI="init.mp4"
                #EXTINF:4.004000,
                00000.m4s
                #EXTINF:4.004000,
                00001.m4s
                #EXTINF:2.002000,
                00002.m4s
                #EXT-X-ENDLIST
                """);
    }

    @Test
    void allQualitiesWithAndWithoutSound() {
        var qualities = List.of(new Quality("720p", 1280, 720, 2500), new Quality("480p", 854, 480, 1050));
        var bits = List.of(new Playlists.Bits(2969026.4, 2889767), new Playlists.Bits(1348562, 1285488));
        assertThat(Playlists.master(qualities, bits, Ratio.of(25), true)).isEqualTo("""
                #EXTM3U
                #EXT-X-VERSION:7
                #EXT-X-INDEPENDENT-SEGMENTS
                #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="sound",NAME="Sound",DEFAULT=YES,AUTOSELECT=YES,CHANNELS="2",URI="sound/index.m3u8"
                #EXT-X-STREAM-INF:BANDWIDTH=2969027,AVERAGE-BANDWIDTH=2889768,RESOLUTION=1280x720,FRAME-RATE=25.000,CODECS="avc1.4d401f,mp4a.40.2",AUDIO="sound"
                720p/index.m3u8
                #EXT-X-STREAM-INF:BANDWIDTH=1348563,AVERAGE-BANDWIDTH=1285489,RESOLUTION=854x480,FRAME-RATE=25.000,CODECS="avc1.4d401f,mp4a.40.2",AUDIO="sound"
                480p/index.m3u8
                """);
        assertThat(Playlists.master(qualities, bits, Ratio.of(25), false))
                .doesNotContain("EXT-X-MEDIA:", "AUDIO=", "mp4a").contains("CODECS=\"avc1.4d401f\"\n720p/index.m3u8\n");
    }

    @Test
    void picturesFromWhatFfprobePrints() throws IOException {
        var printed = "10.000000,K__\n10.080000,___\n10.040000,___\nN/A,___\n30.500000,K__,\n31.000000,___\n";
        var pictures = PictureTimes.read(new ByteArrayInputStream(printed.getBytes(StandardCharsets.US_ASCII)));
        assertThat(pictures.times()).containsExactly(10_000_000, 10_040_000, 10_080_000, 30_500_000, 31_000_000);
        assertThat(pictures.keyframes()).containsExactly(10_000_000, 30_500_000);
        assertThat(pictures.longestWithoutKeyframe()).isEqualTo(20_500_000);
    }
}
