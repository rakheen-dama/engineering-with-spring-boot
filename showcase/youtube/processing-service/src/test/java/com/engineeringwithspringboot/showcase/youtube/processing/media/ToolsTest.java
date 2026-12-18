package com.engineeringwithspringboot.showcase.youtube.processing.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.youtube.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Interrupted;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** How a process is run, shown with a script in ffmpeg's place. What its limits do is ImageTest's: they need Linux. */
class ToolsTest {

    private static final Limits SHORT = Tools.limits(Duration.ofSeconds(20), 0);

    @TempDir
    Path folder;

    private Tools tools(String script) throws IOException {
        var file = Files.writeString(folder.resolve("tool"), "#!/bin/sh\n[ \"$1\" = -version ] && exit 0\n" + script + "\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwx------"));
        var media = new ProcessingProperties.Media(folder, Duration.ofMinutes(10), file.toString(), file.toString(), "", "");
        return new Tools(new ProcessingProperties(null, null, null, media), new SimpleMeterRegistry());
    }

    @Test
    void knowsNothingOfOurEnvironment() throws IOException {
        assertThat(System.getenv()).as("there is something to hide").containsKey("PATH");
        var names = tools("/usr/bin/env").ffprobe("test", SHORT, List.of(), Tools::text).lines()
                .map(l -> l.substring(0, l.indexOf('='))).toList();
        assertThat(names).as("all from the shell itself").isSubsetOf("PWD", "SHLVL", "_", "OLDPWD");
    }

    @Test
    void isKilledWhenItTakesTooLong() throws IOException {
        var tools = tools("echo $$ > " + folder + "/pid; exec /bin/sleep 60");
        assertThatThrownBy(() -> tools.ffmpeg("test", Tools.limits(Duration.ofSeconds(1), 0), List.of()))
                .isInstanceOfSatisfying(Tools.Failed.class, e -> assertThat(e.limit()).isTrue());
        assertThat(alive()).isFalse();
    }

    @Test
    void isKilledWhenTheWaitIsInterrupted() throws Exception {
        var tools = tools("echo $$ > " + folder + "/pid; exec /bin/sleep 60");
        var thrown = new AtomicReference<Throwable>();
        var waiting = Thread.ofVirtual().start(() -> {
            try {
                tools.ffmpeg("test", SHORT, List.of());
            } catch (RuntimeException e) {
                thrown.set(e);
            }
        });
        Awaitility.await().until(() -> Files.exists(folder.resolve("pid")) && Files.size(folder.resolve("pid")) > 1);
        waiting.interrupt();
        assertThat(waiting.join(Duration.ofSeconds(10))).isTrue();
        assertThat(thrown.get()).isInstanceOf(Interrupted.class);
        assertThat(alive()).isFalse();
    }

    @Test
    void whatItSaysStaysInTheLog() throws IOException {
        var tools = tools("echo '/work/secret/path: broken' >&2; exit 1");
        assertThatThrownBy(() -> tools.ffmpeg("test", SHORT, List.of()))
                .isInstanceOfSatisfying(Tools.Failed.class, e -> assertThat(e.limit()).isFalse())
                .hasMessageNotContaining("secret");
    }

    @Test
    void isntReadForEver() throws IOException {
        var tools = tools("exec /usr/bin/yes");
        assertThatThrownBy(() -> tools.ffprobe("test", SHORT, List.of(), Tools::text))
                .isInstanceOfSatisfying(Tools.Failed.class, e -> assertThat(e.limit()).isTrue());
        assertThatThrownBy(() -> tools("exec /usr/bin/yes >&2").ffmpeg("test", Tools.limits(Duration.ofSeconds(1), 0), List.of()))
                .isInstanceOfSatisfying(Tools.Failed.class, e -> assertThat(e.limit()).isTrue());
    }

    private boolean alive() throws IOException {
        long pid = Long.parseLong(Files.readString(folder.resolve("pid")).strip());
        return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
    }
}
