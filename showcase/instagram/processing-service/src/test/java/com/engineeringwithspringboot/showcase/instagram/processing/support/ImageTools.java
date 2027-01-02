package com.engineeringwithspringboot.showcase.instagram.processing.support;

import com.github.dockerjava.api.model.Bind;
import com.github.dockerjava.api.model.Volume;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.images.builder.ImageFromDockerfile;
import com.engineeringwithspringboot.showcase.instagram.processing.ProcessingProperties;

/**
 * The ffmpeg that the service's image has (Debian's), for tests that run outside of it: this machine's may be another version, and
 * Homebrew's can't write WebP at all. It runs in a container that sees the module's build folder under the same path, with its
 * limits: the script in choom's place starts everything there.
 */
public final class ImageTools {

    /** Everything ffmpeg shall see has to be in here. */
    public static final Path BUILD = Path.of("build").toAbsolutePath();

    private static final GenericContainer<?> CONTAINER = new GenericContainer<>(new ImageFromDockerfile("halfstop-media-test", false)
            .withFileFromPath("Dockerfile", Path.of("Dockerfile")).withTarget("media"))
            .withCommand("sleep", "infinity")
            .withCreateContainerCmdModifier(c -> c.getHostConfig().withMemory(900L << 20).withNanoCPUs(2_000_000_000L)
                    .withNetworkMode("none").withBinds(new Bind(BUILD.toString(), new Volume(BUILD.toString()))));
    /** While it is there, ffmpeg doesn't begin with the pieces of the number in it. */
    private static final Path HOLD = BUILD.resolve("tools").resolve("hold-" + ProcessHandle.current().pid());
    private static final Path HELD = HOLD.resolveSibling(HOLD.getFileName() + "-held");
    private static final String SCRIPT;

    static {
        CONTAINER.start();
        SCRIPT = script();
    }

    private ImageTools() {
    }

    private static String script() {
        try {
            var file = Files.createDirectories(BUILD.resolve("tools")).resolve("choom-" + ProcessHandle.current().pid());
            var environment = new StringBuilder();
            for (var name : List.of("DOCKER_HOST", "DOCKER_CONFIG", "HOME")) {
                if (System.getenv(name) != null) {
                    environment.append(' ').append(name).append("='").append(System.getenv(name)).append('\'');
                }
            }
            Files.writeString(file, ("#!/bin/sh\nif [ -e '%1$s' ]; then case \"$*\" in *\"-start_number $(/bin/cat '%1$s') \"*)"
                    + " : > '%2$s'; while [ -e '%1$s' ]; do /bin/sleep 0.05; done ;; esac; fi\n").formatted(HOLD, HELD) + "exec /usr/bin/env" + environment + " '" + Films.tool("docker") + "' exec "
                    + CONTAINER.getContainerId() + " /usr/bin/choom \"$@\"\n");
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwx------"));
            return file.toString();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** So a video that is being made still has work left when something else goes wrong. {@link #letGo} ends it. */
    public static void holdPiece(int number) {
        try {
            Files.writeString(HOLD, Integer.toString(number));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** One of them has got there. */
    public static boolean holds() {
        return Files.exists(HELD);
    }

    public static void letGo() {
        try {
            Files.deleteIfExists(HOLD);
            Files.deleteIfExists(HELD);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static ProcessingProperties.Media settings(Path workDir) {
        return new ProcessingProperties.Media(workDir, "/usr/bin/ffmpeg", "/usr/bin/ffprobe", "/usr/bin/prlimit", SCRIPT);
    }

    /** A new folder that ffmpeg sees. */
    public static Path folder(String name) {
        try {
            return Files.createTempDirectory(Files.createDirectories(BUILD.resolve("tests")), name);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** For making test files, and for looking at published ones. */
    public static void ffmpeg(String... arguments) {
        var command = new ArrayList<>(List.of("ffmpeg", "-v", "error", "-nostdin", "-y"));
        command.addAll(List.of(arguments));
        try {
            var result = CONTAINER.execInContainer(command.toArray(String[]::new));
            if (result.getExitCode() != 0) {
                throw new IllegalStateException("ffmpeg: " + result.getStderr());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    /** As a browser would show it. */
    public static BufferedImage look(Path picture) {
        var png = BUILD.resolve("tests").resolve("look-" + UUID.randomUUID() + ".png");
        ffmpeg("-noautorotate", "-i", picture.toString(), "-frames:v", "1", "-pix_fmt", "rgb24", png.toString());
        try {
            return ImageIO.read(png.toFile());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
