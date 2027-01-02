package com.engineeringwithspringboot.showcase.instagram.processing.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Small films made with this machine's ffmpeg, each once. */
public final class Films {

    private static final Map<String, Path> MADE = new ConcurrentHashMap<>();
    private static final Path FOLDER = Path.of("build/films");

    private Films() {
    }

    public static String tool(String name) {
        var path = System.getProperty("test." + name);
        if (path == null || path.isEmpty()) {
            throw new IllegalStateException(name + " must be on the PATH: brew install ffmpeg");
        }
        return path;
    }

    /** A moving test pattern with a tone. */
    public static Path film(String size, int seconds) {
        return make("film-" + size + "-" + seconds + ".mp4", "-f", "lavfi", "-i", "testsrc2=s=" + size + ":r=25:d=" + seconds,
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=" + seconds, "-c:v", "libx264",
                "-preset", "ultrafast", "-g", "50", "-keyint_min", "50", "-sc_threshold", "0", "-pix_fmt", "yuv420p",
                "-c:a", "aac", "-shortest");
    }

    public static Path make(String name, String... arguments) {
        return MADE.computeIfAbsent(name, n -> {
            try {
                Files.createDirectories(FOLDER);
                var file = FOLDER.resolve(n).toAbsolutePath();
                var command = new ArrayList<>(List.of(tool("ffmpeg"), "-v", "error", "-y", "-nostdin"));
                command.addAll(List.of(arguments));
                command.add(file.toString());
                var process = new ProcessBuilder(command).redirectErrorStream(true).start();
                var said = new String(process.getInputStream().readAllBytes());
                if (process.waitFor() != 0) {
                    throw new IllegalStateException("ffmpeg: " + said);
                }
                return file;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    public static Path text(String name, String text) {
        try {
            Files.createDirectories(FOLDER);
            return Files.writeString(FOLDER.resolve(name).toAbsolutePath(), text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
