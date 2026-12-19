package com.engineeringwithspringboot.showcase.youtube.processing.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.engineeringwithspringboot.showcase.youtube.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Films;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

/** From a file to all that is published of it, with this machine's ffmpeg: is every picture there, and the right one? */
class TranscoderTest {

    @TempDir
    Path folder;

    private Tools tools;
    private Cutter cutter;
    private Check check;

    @BeforeEach
    void start() {
        var media = new ProcessingProperties.Media(folder, Duration.ofMinutes(10), Films.tool("ffmpeg"), Films.tool("ffprobe"),
                "", "");
        var settings = new ProcessingProperties(null, null, null, media);
        tools = new Tools(settings, new SimpleMeterRegistry());
        cutter = new Cutter(tools, settings);
        check = new Check(tools, JsonMapper.builder().build(), settings);
    }

    private record Clip(Source source, Cut cut, Map<Integer, Path> chunks, Path sound) {
    }

    private Clip cut(Path film) throws IOException {
        var work = Files.createTempDirectory(folder, "clip");
        var file = Files.copy(film, work.resolve("source"));
        var chunks = new HashMap<Integer, Path>();
        var source = check.look(file);
        var soundFile = Files.createDirectory(work.resolve("sound")).resolve("sound.mka");
        var cut = cutter.cut(file, source, new Cutter.Taker() {

            @Override
            public void sound(Path file) {
                copy(file, soundFile);
            }

            @Override
            public void chunk(Cut.Chunk chunk, Path file) {
                chunks.put(chunk.index(), copy(file, work.resolve("chunk-" + chunk.index() + ".mkv")));
            }
        });
        return new Clip(source, cut, chunks, soundFile);
    }

    private static Path copy(Path file, Path to) {
        try {
            return Files.copy(file, to);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** How bright each picture of one piece is, on average, of 256 steps. */
    private List<Double> piece(Clip clip, Cut.Piece piece) throws Exception {
        new Transcoder(tools).piece(clip.chunks.get(piece.chunk().index()), piece, clip.source.qualities().getFirst(),
                clip.cut.rate(), clip.cut.zero(), clip.source.rotation());
        var work = clip.sound.getParent().getParent();
        var whole = new ByteArrayOutputStream();
        whole.write(Files.readAllBytes(work.resolve("init.mp4")));
        whole.write(Files.readAllBytes(work.resolve(Playlists.piece(piece.index()))));
        return brightness(Files.write(work.resolve("played-" + piece.index() + ".mp4"), whole.toByteArray()));
    }

    private static List<Double> brightness(Path file) throws Exception {
        var process = new ProcessBuilder(Films.tool("ffmpeg"), "-v", "error", "-nostdin", "-i", file.toString(), "-vf",
                "scale=16:8,format=gray", "-fps_mode", "passthrough", "-f", "rawvideo", "-")
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        var all = process.getInputStream().readAllBytes();
        var pictures = new ArrayList<Double>();
        for (int at = 0; at < all.length; at += 128) {
            int sum = 0;
            for (int i = 0; i < 128; i++) {
                sum += all[at + i] & 0xff;
            }
            pictures.add(sum / 128.0);
        }
        return pictures;
    }

    static Stream<Arguments> pictureAndSound() {
        return Stream.of("24", "24000/1001", "25", "30", "50", "60000/1001", "60", "120", "varies")
                .flatMap(rate -> Stream.of(0, 1).flatMap(more -> Stream.of(0.0, 0.3, 4.0, 9.0)
                        .map(longer -> Arguments.of(rate, more, longer))));
    }

    /**
     * About 4 s of pictures, an even number or one more, so that the last is shown right before the second piece begins or with
     * it; and sound that goes on for longer. The last picture is white and no other is.
     */
    @ParameterizedTest(name = "{0} a second, {1} more, {2} s of sound after it")
    @MethodSource("pictureAndSound")
    void theLastPictureIsShownUntilTheSoundEnds(String rate, int more, double longer) throws Exception {
        boolean varies = rate.equals("varies");
        var real = Ratio.parse(varies ? "60" : rate);
        long last = 2 * Math.round(2 * real.toDouble()) + more - 1;
        double pictures = (last + 1) / real.toDouble();
        var film = Films.make("white-at-the-end-" + rate.replace('/', '-') + "-" + more + "-" + longer + ".mp4",
                "-f", "lavfi", "-i", "testsrc2=s=128x72:r=" + real + ":d=20",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=" + (pictures + longer),
                "-vf", "lutyuv=y=235:u=128:v=128:enable='eq(n," + last + ")',select='lte(n," + last + ")"
                        + (varies ? "*(not(mod(n,3))+not(mod(n,7))+eq(n," + last + "))" : "") + "'",
                "-fps_mode", "passthrough", "-map", "0:v", "-map", "1:a", "-c:v", "libx264", "-preset", "ultrafast",
                "-pix_fmt", "yuv420p", "-c:a", "aac");

        var clip = cut(film);
        var cut = clip.cut;
        assertThat(cut.length().toDouble()).as("the clip is as long as its sound").isCloseTo(pictures + longer, within(0.1));
        assertThat(cut.rate().toDouble()).isLessThan(30.1);
        long white = Math.round(last / real.toDouble() * cut.rate().toDouble() - 1 / 16.0);
        long next = 0;
        for (var piece : cut.pieces()) {
            var shown = piece(clip, piece);
            assertThat(shown).as("pictures of piece %s", piece.index()).hasSize((int) piece.frames());
            for (var bright : shown) {
                if (next++ >= white) {
                    assertThat(bright).as("picture %s is the last one", next - 1).isGreaterThan(220);
                } else {
                    assertThat(bright).as("picture %s is one before it", next - 1).isLessThan(200);
                }
            }
        }
        assertThat(next).isEqualTo(cut.frames());

        var still = cut.piece(cut.count() / 3);
        var chunk = clip.chunks.get(still.chunk().index());
        new Transcoder(tools).still(chunk, still, clip.source.qualities().getFirst(), cut.rate(), cut.zero(), 0);
        assertThat(brightness(chunk.resolveSibling("still.jpg"))).singleElement().satisfies(bright ->
                assertThat(bright > 220).as("the still is the last picture").isEqualTo(still.first() >= white));

        new Transcoder(tools).sound(clip.sound, cut);
        var heard = Playlists.lengths(Files.readString(clip.sound.resolveSibling("index.m3u8")));
        var seen = Playlists.lengths(Playlists.quality(cut));
        assertThat(heard).hasSameSizeAs(seen).hasSize(cut.count());
        assertThat(seen.stream().mapToDouble(s -> s).sum()).isCloseTo(cut.length().toDouble(), within(0.001));
        assertThat(heard.stream().mapToDouble(s -> s).sum()).isCloseTo(cut.length().toDouble(), within(0.05));
    }

    /** Slides at an odd pace: the last one is shown from a moment that is no whole picture of the clip, and then for long. */
    @ParameterizedTest
    @MethodSource("slides")
    void theLastSlideIsShownUntilTheSoundEnds(String rate, int slides, double seconds) throws Exception {
        var film = Films.make("slides-" + rate.replace('/', '-') + "-" + slides + ".mp4", "-f", "lavfi", "-i",
                "testsrc2=s=128x72:r=" + rate + ":d=200", "-f", "lavfi", "-i", "sine=duration=" + seconds, "-vf",
                "trim=end_frame=" + slides, "-fps_mode", "passthrough", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-c:a", "aac");
        var clip = cut(film);
        for (var piece : clip.cut.pieces()) {
            assertThat(piece(clip, piece)).as("pictures of piece %s", piece.index()).hasSize((int) piece.frames());
        }
        assertThat(clip.cut.length().toDouble()).isCloseTo(seconds, within(0.1 + 0.5 / clip.cut.rate().toDouble()));
    }

    static Stream<Arguments> slides() {
        return Stream.of(Arguments.of("3/7", 3, 24.0), Arguments.of("10/73", 2, 23.0), Arguments.of("9/8", 5, 17.0),
                Arguments.of("25", 1, 10.0));
    }

    /** ffmpeg ends with 0 when a chunk has no picture for a piece: the file it leaves is whole, and empty. */
    @Test
    void aPieceWithoutItsPicturesIsNeverTaken() throws Exception {
        var clip = cut(Films.film("320x180", 9));
        var first = clip.cut.piece(0);
        var tooLate = new Cut.Piece(7, 700, 100, first.chunk(), null);
        assertThatThrownBy(() -> piece(clip, tooLate)).isInstanceOfSatisfying(Unusable.class,
                e -> assertThat(e.reason()).isEqualTo(Reason.DAMAGED));
        assertThatThrownBy(() -> new Transcoder(tools).still(clip.chunks.get(0), tooLate, clip.source.qualities().getFirst(),
                clip.cut.rate(), clip.cut.zero(), 0)).isInstanceOfSatisfying(Unusable.class,
                e -> assertThat(e.reason()).isEqualTo(Reason.DAMAGED));
    }

    /** An old decoder says -1 of what it can't read, and ffmpeg translates that: "Operation not permitted". */
    @Test
    void anOldFilmWithDamageIsDamagedAndNotOurFault() throws Exception {
        var film = Files.readAllBytes(Films.make("old.avi", "-f", "lavfi", "-i", "testsrc2=s=320x180:r=25:d=9", "-c:v",
                "msmpeg4v3", "-g", "50"));
        var text = new String(film, StandardCharsets.ISO_8859_1);
        int picture = 0;
        for (int at = text.indexOf("00dc", text.indexOf("movi")); at >= 0 && at < text.indexOf("idx1"); at = text.indexOf("00dc", at + 1)) {
            if (picture++ >= 20) {
                film[at + 8] = (byte) 0xff;                  // its first two bits say what kind of picture it is: there is no fourth
            }
        }
        var clip = cut(Files.write(folder.resolve("old-damaged.avi"), film));
        assertThatThrownBy(() -> {
            for (var piece : clip.cut.pieces()) {
                piece(clip, piece);
            }
        }).isInstanceOfSatisfying(Unusable.class, e -> assertThat(e.reason()).isEqualTo(Reason.DAMAGED));
    }
}
