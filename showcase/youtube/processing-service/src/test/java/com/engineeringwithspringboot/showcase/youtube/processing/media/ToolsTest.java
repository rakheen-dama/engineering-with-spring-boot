package com.engineeringwithspringboot.showcase.youtube.processing.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.youtube.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Interrupted;
import com.engineeringwithspringboot.showcase.youtube.processing.support.OurFault;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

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
        var tools = tools("echo $$ > '" + folder + "/pid'; exec /bin/sleep 60");
        assertThatThrownBy(() -> tools.ffmpeg("test", Tools.limits(Duration.ofSeconds(1), 0), List.of()))
                .isInstanceOfSatisfying(Tools.Failed.class, e -> assertThat(e.limit()).isTrue());
        assertThat(alive()).isFalse();
    }

    @Test
    void isKilledWhenTheWaitIsInterrupted() throws Exception {
        var tools = tools("echo $$ > '" + folder + "/pid'; exec /bin/sleep 60");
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

    /** What ffmpeg 7.1.6 and ffprobe really said and how they ended, each tried on a small full disk. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "228 | [out#0/matroska @ 0xa] Error closing file: No space left on device",
            "1   | av_interleaved_write_frame(): No space left on device",
            "254 | Error opening input files: No such file or directory",
            "1   | /work/task-1/source: No such file or directory",
            "226 | Error opening output files: Read-only file system",
            "127 | prlimit: failed to execute /usr/bin/ffmpeg: No such file or directory",
            "1   | prlimit: failed to set the CPU resource limit: Operation not permitted",
            "11  | Error creating thread: Resource temporarily unavailable"})
    void whatIsWrongOnOurSideSaysNothingAboutTheFile(int exit, String words) throws IOException {
        var tools = tools("echo '" + words + "' >&2; exit " + exit);
        assertThatThrownBy(() -> tools.ffmpeg("test", SHORT, List.of())).isInstanceOf(OurFault.class);
        assertThatThrownBy(() -> tools.ffprobe("test", SHORT, List.of(), Tools::text)).isInstanceOf(OurFault.class);
    }

    /** When memory runs out, ffmpeg is the first to go, whoever used it. */
    @Test
    void beingKilledByOthersSaysNothingAboutTheFileEither() throws IOException {
        var tools = tools("kill -9 $$");
        assertThatThrownBy(() -> tools.ffmpeg("test", SHORT, List.of())).isInstanceOf(OurFault.class);
    }

    /** A file that ends too early is "Input/output error" to ffmpeg as well: only if we can't read it ourselves is it us. */
    @Test
    void anErrorWhileReadingIsOursOnlyIfTheFileCantBeRead() throws IOException {
        var tools = tools("echo 'Error opening input: Input/output error' >&2; exit 251");
        var there = Files.writeString(folder.resolve("there"), "x").toString();
        assertThatThrownBy(() -> tools.ffmpeg("test", SHORT, List.of("-i", there))).isInstanceOf(Tools.Failed.class);
        assertThatThrownBy(() -> tools.ffmpeg("test", SHORT, List.of("-i", folder.toString()))).isInstanceOf(OurFault.class);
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
