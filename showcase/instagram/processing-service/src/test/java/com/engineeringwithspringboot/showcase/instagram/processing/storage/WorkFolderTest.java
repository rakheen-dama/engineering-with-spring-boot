package com.engineeringwithspringboot.showcase.instagram.processing.storage;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.instagram.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Settings;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Several instances on one volume: each leaves the others' files alone, and clears up after those that were killed. */
class WorkFolderTest {

    @TempDir
    Path volume;

    private static WorkFolder instance(Path volume) throws IOException {
        return new WorkFolder(Settings.with(
                new ProcessingProperties.Media(volume, "", "", "", "")));
    }

    /** Another instance: a process of its own, with a file it is working on. Prints where that is, and stays. */
    static final class Another {

        public static void main(String[] arguments) throws Exception {
            var file = instance(Path.of(arguments[0])).open(() -> { }).file("source");
            Files.writeString(file, "half a film");
            System.out.println(file);
            Thread.sleep(Duration.ofMinutes(2));
        }
    }

    @Test
    void twoInstancesInOneProcessLeaveEachOtherAlone() throws IOException {
        var first = Files.writeString(instance(volume).open(() -> { }).file("source"), "half a film");
        var second = Files.writeString(instance(volume).open(() -> { }).file("source"), "half a film");
        instance(volume);
        assertThat(first).exists();
        assertThat(second).exists();
    }

    @Test
    void aRunningInstancesFilesStayAndAKilledOnesGo() throws Exception {
        var another = new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(), "-cp",
                System.getProperty("java.class.path"), Another.class.getName(), volume.toString())
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try {
            var lines = another.inputReader().lines().iterator();
            var line = lines.next();
            while (!line.endsWith("source")) {
                line = lines.next();
            }
            var file = Path.of(line);
            instance(volume);
            assertThat(file).as("it is still working on it").exists();

            another.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
            assertThat(file).exists();
            instance(volume);
            assertThat(file).as("nobody will come back for it").doesNotExist();
            assertThat(file.getParent().getParent()).doesNotExist();
        } finally {
            another.destroyForcibly();
        }
    }

    /** Asked while the task's own files are still there: a moment later they aren't, and the disk looks as if nothing had been. */
    @Test
    void whoeverHadNoRoomIsTold() throws IOException {
        var settings = Settings.with(new ProcessingProperties.Media(volume, "", "", "", ""));
        var full = new AtomicInteger();
        new WorkFolder(settings, 0).open(full::incrementAndGet).close();
        assertThat(full).hasValue(0);
        new WorkFolder(settings, Long.MAX_VALUE).open(full::incrementAndGet).close();
        assertThat(full).hasValue(1);
    }
}
