package com.engineeringwithspringboot.showcase.youtube.processing.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.engineeringwithspringboot.showcase.youtube.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Films;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Random;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class CutterTest {

    private static final String[] TALK = {"-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=20"};
    private static final String[] BOTH = {"-map", "0:v", "-map", "1:a", "-c:a", "aac"};

    @TempDir
    Path folder;

    private SimpleMeterRegistry meters;

    /** Checked and cut as a task would, its chunks thrown away. */
    private Cut cut(byte[] film) throws IOException {
        var file = Files.write(Files.createTempDirectory(folder, "cut").resolve("source"), film);
        var media = new ProcessingProperties.Media(folder, Duration.ofMinutes(10), Films.tool("ffmpeg"), Films.tool("ffprobe"),
                "", "");
        var settings = new ProcessingProperties(null, null, null, media);
        meters = new SimpleMeterRegistry();
        var tools = new Tools(settings, meters);
        return new Cutter(tools, settings).cut(file, new Check(tools, JsonMapper.builder().build(), settings).look(file),
                new Cutter.Taker() {

                    @Override
                    public void sound(Path file) {
                    }

                    @Override
                    public void chunk(Cut.Chunk chunk, Path file) {
                        assertThat(file).isNotEmptyFile();
                    }
                });
    }

    private void lasts(double seconds, byte[] film) throws IOException {
        assertThat(cut(film).length().toDouble()).isCloseTo(seconds, within(0.05));
    }

    private void refused(Reason reason, byte[] film) {
        assertThatThrownBy(() -> cut(film))
                .isInstanceOfSatisfying(Unusable.class, e -> assertThat(e.reason()).isEqualTo(reason));
    }

    private static byte[] film(String name, String[]... arguments) throws IOException {
        return Files.readAllBytes(Films.make(name, Stream.of(arguments).flatMap(Stream::of).toArray(String[]::new)));
    }

    private static String[] x(String... arguments) {
        return arguments;
    }

    private static String[] pattern(String source) {
        return x("-f", "lavfi", "-i", "testsrc2=s=320x180:" + source);
    }

    private static byte[] twentySeconds(String name, String... more) throws IOException {
        return film(name, pattern("r=25:d=20"), TALK, x("-c:v", "libx264", "-preset", "ultrafast", "-g", "50", "-pix_fmt",
                "yuv420p"), BOTH, more);
    }

    /** The picture stands still and somebody goes on talking. */
    @Test
    void aClipLastsAsLongAsItsSound() throws IOException {
        lasts(20, film("still-at-the-end.mp4", pattern("r=25:d=20"), TALK, x("-vf", "select='lt(t,8)'", "-fps_mode", "vfr"), BOTH));
        lasts(20, film("one-picture-and-a-talk.mp4", pattern("r=25:d=20"), TALK, x("-vf", "select='eq(n,0)'", "-fps_mode", "vfr"), BOTH));
        lasts(20, film("sound-of-12.mp4", pattern("r=25:d=20"), TALK, x("-af", "atrim=end=12"), BOTH));
    }

    /** Slides: the last one is shown for as long as the others, sound or not. */
    @Test
    void aClipLastsUntilItsLastPictureEnds() throws IOException {
        lasts(20, film("slides.mp4", pattern("r=1/5:d=20"), TALK, BOTH));
        lasts(20, film("slides-without-sound.mp4", pattern("r=1/5:d=20")));
    }

    @Test
    void whatTheHeaderSaysChangesNothing() throws IOException {
        var film = twentySeconds("twenty.mp4");
        assertThat(cut(film).frames()).isEqualTo(500);
        assertThat(cut(withLengthInTheHeader(film, 500)).frames()).isEqualTo(500);
        assertThat(cut(withLengthInTheHeader(film, 3)).frames()).isEqualTo(500);
        assertThat(cut(withLengthInTheHeader(film, 0)).frames()).isEqualTo(500);
    }

    /** It begins well, and its index goes on after its end. */
    @Test
    void aFileThatWasCutOffIsDamaged() throws IOException {
        var film = twentySeconds("index-first.mp4", "-movflags", "+faststart");
        refused(Reason.DAMAGED, first(0.55, film));
        refused(Reason.DAMAGED, first(0.9, film));
        refused(Reason.DAMAGED, first(0.55, twentySeconds("twenty.mkv")));
    }

    /** Files that look a little like one, and are all there, or as good as. */
    @Test
    void anHonestFileIsnt() throws IOException {
        var film = twentySeconds("index-first.mp4", "-movflags", "+faststart");
        lasts(20, Arrays.copyOf(film, film.length - 1500));                                          // a few pictures
        lasts(20, noisy(film));
        lasts(20, noisy(twentySeconds("twenty.mkv")));
        lasts(20, film("two-sounds.mp4", pattern("r=25:d=20"), x("-f", "lavfi", "-i", "sine=d=40"),
                x("-map", "0:v", "-map", "1:a", "-map", "1:a", "-c:a", "aac", "-filter:a:0", "atrim=end=20")));
        // A browser's recording says nothing about its length: one that was cut off is a shorter one.
        var recording = twentySeconds("recording.webm", "-c:v", "libvpx", "-deadline", "realtime", "-c:a", "libopus", "-live", "1");
        lasts(20, recording);
        assertThat(cut(first(0.55, recording)).length().toDouble()).isBetween(5.0, 15.0);
    }

    private static byte[] first(double share, byte[] film) {
        return Arrays.copyOf(film, (int) (film.length * share));
    }

    /** A tenth of it, in the middle, is noise. */
    private static byte[] noisy(byte[] film) {
        var noise = new byte[film.length / 10];
        new Random(7).nextBytes(noise);
        System.arraycopy(noise, 0, film, film.length / 2, noise.length);
        return film;
    }

    /** In the film's header and in each track's, but not in the tables that say when each picture is shown. */
    private static byte[] withLengthInTheHeader(byte[] film, int seconds) {
        var copy = ByteBuffer.wrap(film.clone());
        var text = new String(film, StandardCharsets.ISO_8859_1);
        for (var box : new String[] {"mvhd", "mdhd"}) {                 // version and flags, two dates, units a second, length
            for (int at = text.indexOf(box); at >= 0; at = text.indexOf(box, at + 1)) {
                copy.putInt(at + 20, seconds * copy.getInt(at + 16));
            }
        }
        return copy.array();
    }

    /** The header says 10 s, the last picture says otherwise: the time for encoding it again would follow from that. */
    @Test
    void aFileThatLiesAboutItsLengthIsRefusedBeforeAnythingIsEncoded() throws IOException {
        refused(Reason.TOO_LONG, lastPictureMuchLater(film("b-frames.mp4", pattern("r=25:d=10"), x("-c:v", "libx264", "-bf", "2",
                "-pix_fmt", "yuv420p"))));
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
