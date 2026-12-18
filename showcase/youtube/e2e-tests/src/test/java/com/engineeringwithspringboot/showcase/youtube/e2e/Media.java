package com.engineeringwithspringboot.showcase.youtube.e2e;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/** This machine's ffmpeg, the file to upload (ffmpeg's own test pattern and a tone), and its fingerprint. */
final class Media {

    private static final Path FOLDER = Path.of("build", "e2e").toAbsolutePath();

    private Media() {
    }

    /**
     * What processing-service runs. prlimit and choom set limits, and exist on Linux only: elsewhere a stand-in runs what
     * comes after their {@code --}, without any limit.
     */
    static Map<String, String> tools() {
        return Map.of("FFMPEG", onPath("ffmpeg").orElseThrow(() -> new IllegalStateException("this test needs ffmpeg on the PATH")),
                "FFPROBE", onPath("ffprobe").orElseThrow(() -> new IllegalStateException("this test needs ffprobe on the PATH")),
                "PRLIMIT", onPath("prlimit").orElseGet(Media::justRunIt),
                "CHOOM", onPath("choom").orElseGet(Media::justRunIt));
    }

    /** 12 s of 1280x720 at 25 pictures a second, hard to compress: more than one part of 5 MiB. */
    static byte[] clip() {
        var file = FOLDER.resolve("clip.mp4");
        try {
            Files.createDirectories(FOLDER);
            var process = new ProcessBuilder(List.of(tools().get("FFMPEG"), "-hide_banner", "-nostdin", "-loglevel", "error", "-y",
                    "-f", "lavfi", "-i", "testsrc2=s=1280x720:r=25:d=12",
                    "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=12",
                    "-vf", "noise=alls=40:allf=t,format=yuv420p", "-c:v", "libx264", "-preset", "ultrafast", "-b:v", "6M",
                    "-minrate", "6M", "-maxrate", "6M", "-bufsize", "6M", "-g", "50", "-c:a", "aac", "-shortest", file.toString()))
                    .inheritIO().start();
            if (process.waitFor() != 0) {
                throw new IllegalStateException("ffmpeg couldn't make the clip");
            }
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** contracts/storage.md, "The fingerprint". */
    static String fingerprint(byte[] file) {
        int mib = 1 << 20;
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            hash.update((file.length + "\n").getBytes(UTF_8));
            hash.update(Arrays.copyOfRange(file, 0, Math.min(file.length, mib)));
            hash.update(Arrays.copyOfRange(file, Math.max(0, file.length - mib), file.length));
            return HexFormat.of().formatHex(hash.digest());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Optional<String> onPath(String program) {
        return Stream.of(System.getenv("PATH").split(File.pathSeparator)).map(folder -> Path.of(folder, program))
                .filter(Files::isExecutable).map(Path::toString).findFirst();
    }

    private static String justRunIt() {
        try {
            Files.createDirectories(FOLDER);
            var script = Files.writeString(FOLDER.resolve("without-limits.sh"), """
                    #!/bin/sh
                    while [ "$1" != "--" ]; do shift; done
                    shift
                    exec "$@"
                    """);
            Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));
            return script.toString();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
