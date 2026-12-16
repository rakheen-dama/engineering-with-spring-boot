package com.engineeringwithspringboot.youtube.systemtests.support;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Test videos, made with ffmpeg from its own test sources (a moving test pattern and a tone: nobody's content), and
 * ffprobe, to read what was published. The uploads are "camcorder" files: MPEG-4 Part 2 video and MP3 audio in AVI,
 * which no browser plays (episode 2), with a keyframe every 2 s.
 */
public final class Media {

    public static final String FFMPEG = System.getProperty("ewsb.ffmpeg", "ffmpeg");
    public static final String FFPROBE = System.getProperty("ewsb.ffprobe", "ffprobe");

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Path DIR = Path.of("build", "test-videos");

    private Media() {
    }

    /** A camcorder upload of {@code seconds}, at about {@code videoKbps}; made once per JVM and reused. */
    public static synchronized Path camcorder(int seconds, int videoKbps) {
        var file = DIR.resolve("camcorder-%ds-%dk.avi".formatted(seconds, videoKbps)).toAbsolutePath();
        if (Files.exists(file)) {
            return file;
        }
        try {
            Files.createDirectories(DIR);
            var tmp = Files.createTempFile(DIR, "camcorder", ".avi");
            run(List.of(FFMPEG, "-hide_banner", "-loglevel", "error", "-y",
                    "-f", "lavfi", "-i", "testsrc2=size=640x360:rate=25:duration=" + seconds,
                    "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100:duration=" + seconds,
                    "-c:v", "mpeg4", "-b:v", videoKbps + "k", "-maxrate", videoKbps + "k", "-bufsize", videoKbps + "k",
                    "-g", "50", "-c:a", "libmp3lame", "-b:a", "128k", "-shortest", tmp.toString()));
            Files.move(tmp, file);
            return file;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** What ffprobe says about a file or URL: format and streams. */
    public static JsonNode probe(String fileOrUrl) {
        try {
            var out = Files.createTempFile("probe", ".json");
            try {
                run(List.of(FFPROBE, "-v", "error", "-show_entries",
                        "format=format_name,duration,bit_rate:stream=codec_type,codec_name,profile,width,height",
                        "-of", "json", "-o", out.toString(), fileOrUrl));
                return JSON.readTree(Files.readString(out));
            } finally {
                Files.deleteIfExists(out);
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The codec of the first stream of a type ({@code video}, {@code audio}) in a probe, or null. */
    public static String codec(JsonNode probe, String type) {
        return stream(probe, type) == null ? null : stream(probe, type).path("codec_name").asString(null);
    }

    public static JsonNode stream(JsonNode probe, String type) {
        for (var stream : probe.withArray("streams")) {
            if (stream.path("codec_type").asString("").equals(type)) {
                return stream;
            }
        }
        return null;
    }

    public static double duration(JsonNode probe) {
        return Double.parseDouble(probe.path("format").path("duration").asString("0"));
    }

    private static void run(List<String> command) {
        try {
            var log = Files.createTempFile("ffmpeg", ".log");
            try {
                var process = new ProcessBuilder(new ArrayList<>(command)).redirectErrorStream(true)
                        .redirectOutput(log.toFile()).start();
                if (!process.waitFor(2, TimeUnit.MINUTES) || process.exitValue() != 0) {
                    process.destroyForcibly();
                    throw new IllegalStateException(String.join(" ", command) + ": " + Files.readString(log));
                }
            } finally {
                Files.deleteIfExists(log);
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    static String fmt(double d) {
        return String.format(Locale.ROOT, "%.3f", d);
    }
}
