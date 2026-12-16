package com.engineeringwithspringboot.youtube.processing.media;

import com.engineeringwithspringboot.youtube.processing.ProcessingProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs ffmpeg and ffprobe as processes. While one runs, {@code tick} is called every second: an activity heartbeats
 * there, so Temporal notices a dead worker within its heartbeat timeout. An interrupted wait kills the process.
 */
@Component
public class Ffmpeg {

    private static final Duration LIMIT = Duration.ofMinutes(30);

    private final String ffmpeg;
    private final String ffprobe;
    private final JsonMapper json;

    public Ffmpeg(ProcessingProperties properties, JsonMapper json) {
        this.ffmpeg = properties.media().ffmpeg();
        this.ffprobe = properties.media().ffprobe();
        this.json = json;
    }

    public void ffmpeg(List<String> args, Runnable tick) {
        var command = new ArrayList<String>();
        command.add(ffmpeg);
        command.addAll(List.of("-hide_banner", "-nostdin", "-loglevel", "error", "-y"));
        command.addAll(args);
        run(command, tick);
    }

    /** ffprobe's JSON for {@code -show_entries entries}. */
    public JsonNode probe(Path file, String entries) {
        try {
            var out = Files.createTempFile(file.getParent(), "probe", ".json");
            try {
                run(List.of(ffprobe, "-v", "error", "-show_entries", entries, "-of", "json", "-o", out.toString(),
                        file.toString()), () -> { });
                return json.readTree(Files.readString(out));
            } finally {
                Files.deleteIfExists(out);
            }
        } catch (IOException e) {
            throw new MediaException("ffprobe " + file + ": " + e.getMessage(), e);
        }
    }

    private void run(List<String> command, Runnable tick) {
        Path log = null;
        Process process = null;
        try {
            log = Files.createTempFile("ffmpeg", ".log");
            process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            long deadline = System.nanoTime() + LIMIT.toNanos();
            while (!process.waitFor(1, TimeUnit.SECONDS)) {
                tick.run();
                if (System.nanoTime() > deadline) {
                    throw new MediaException(command.getFirst() + " ran longer than " + LIMIT, null);
                }
            }
            if (process.exitValue() != 0) {
                throw new ExitedWithError(String.join(" ", command) + " exited " + process.exitValue() + ": "
                        + tail(log));
            }
        } catch (IOException e) {
            throw new MediaException(command.getFirst() + ": " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MediaException(command.getFirst() + " interrupted", e);
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
            if (log != null) {
                try {
                    Files.deleteIfExists(log);
                } catch (IOException ignored) {
                    // a temp file
                }
            }
        }
    }

    private static String tail(Path log) throws IOException {
        var text = Files.readString(log);
        return text.length() > 2000 ? text.substring(text.length() - 2000) : text;
    }

    /** ffmpeg or ffprobe couldn't run to the end: interrupted, too slow, not started. Worth retrying. */
    public static class MediaException extends RuntimeException {
        public MediaException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** ffmpeg or ffprobe ran and refused the input (a non-zero exit). The same input will be refused again. */
    public static class ExitedWithError extends MediaException {
        public ExitedWithError(String message) {
            super(message, null);
        }
    }
}
