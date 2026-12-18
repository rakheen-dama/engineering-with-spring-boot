package com.engineeringwithspringboot.showcase.youtube.processing.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.youtube.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Films;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class CutterTest {

    @TempDir
    Path folder;

    /** The header says 10 s, the last picture says otherwise: the time for encoding it again would follow from that. */
    @Test
    void aFileThatLiesAboutItsLengthIsRefusedBeforeAnythingIsEncoded() throws IOException {
        var file = folder.resolve("source");
        Files.write(file, lastPictureMuchLater(Files.readAllBytes(Films.make("b-frames.mp4", "-f", "lavfi", "-i",
                "testsrc2=s=320x180:r=25:d=10", "-c:v", "libx264", "-bf", "2", "-pix_fmt", "yuv420p"))));
        var media = new ProcessingProperties.Media(folder, Duration.ofMinutes(10), Films.tool("ffmpeg"), Films.tool("ffprobe"),
                "", "");
        var settings = new ProcessingProperties(null, null, null, media);
        var meters = new SimpleMeterRegistry();
        var tools = new Tools(settings, meters);
        var source = new Check(tools, JsonMapper.builder().build(), settings).look(file);

        assertThatThrownBy(() -> new Cutter(tools, settings).cut(file, source, null))
                .isInstanceOfSatisfying(Unusable.class, e -> assertThat(e.reason()).isEqualTo(Reason.TOO_LONG));
        assertThat(meters.find("media.processes").tag("what", "space-keyframes").timer()).as("encoded again").isNull();
    }

    /** Changes the table of "shown so much later than stored": its last entry becomes a day. */
    private static byte[] lastPictureMuchLater(byte[] film) {
        int table = new String(film, StandardCharsets.ISO_8859_1).indexOf("ctts");
        var bytes = ByteBuffer.wrap(film);
        int entries = bytes.getInt(table + 8);
        bytes.putInt(table + 12 + 8 * (entries - 1) + 4, 24 * 3600 * 12_800);      // ffmpeg counts 12,800 a second at 25 pictures
        return film;
    }
}
