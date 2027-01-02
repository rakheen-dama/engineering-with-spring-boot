package com.engineeringwithspringboot.showcase.instagram.processing.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.instagram.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Interrupted;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Killed;
import com.engineeringwithspringboot.showcase.instagram.processing.support.OurFault;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Settings;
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
import org.junit.jupiter.params.provider.ValueSource;

/** How a process is run, shown with a script in ffmpeg's place. What its limits do is ImageTest's: they need Linux. */
class ToolsTest {

    private static final Limits SHORT = Tools.limits(Duration.ofSeconds(20), 0);

    @TempDir
    Path folder;

    private Tools tools(String script) throws IOException {
        var file = Files.writeString(folder.resolve("tool"), "#!/bin/sh\ncase \"$*\" in -version|*-encoders) exit 0 ;; esac\n" + script + "\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwx------"));
        var media = new ProcessingProperties.Media(folder, file.toString(), file.toString(), "", "");
        return new Tools(Settings.with(media), new SimpleMeterRegistry());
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

    /** What ffmpeg 7.1.6 and ffprobe really said and how they ended, tried on a small full disk; the last two are from the sources. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "228 | [out#0/matroska @ 0xa] Error closing file: No space left on device",
            "1   | av_interleaved_write_frame(): No space left on device",
            "254 | Error opening input files: No such file or directory",
            "1   | /work/task-1/source: No such file or directory",
            "226 | Error opening output files: Read-only file system",
            "127 | prlimit: failed to execute /usr/bin/ffmpeg: No such file or directory",
            "1   | prlimit: failed to set the CPU resource limit: Operation not permitted",
            "1   | choom: failed to set score adjust value: Permission denied"})
    void whatIsWrongOnOurSideSaysNothingAboutTheFile(int exit, String words) throws IOException {
        var tools = tools("echo '" + words + "' >&2; exit " + exit);
        assertThatThrownBy(() -> tools.ffmpeg("test", SHORT, List.of())).isInstanceOf(OurFault.class);
        assertThatThrownBy(() -> tools.ffprobe("test", SHORT, List.of(), Tools::text)).isInstanceOf(OurFault.class);
    }

    /**
     * A thread's stack counts towards the memory that ffmpeg may have, and to the system that is the same word as "no more threads for this
     * container". Which of the two it was, the container's own count of refused threads says.
     */
    @Test
    void aThreadThatCantBeStartedIsTheMemoryLimitUnlessTheContainerHasNoneLeft() throws IOException {
        var refused = Files.writeString(folder.resolve("pids.events"), "max 3\n");
        var says = "echo '[vf#0:0 @ 0xa] pthread_create() failed: Resource temporarily unavailable' >&2; exit 245";
        for (var counter : List.of(refused, folder.resolve("not-there"))) {
            var tools = limited(says, counter);
            assertThatThrownBy(() -> tools.ffmpeg("test", SHORT, List.of()))
                    .isInstanceOfSatisfying(Tools.Failed.class, e -> assertThat(e.limit()).isTrue());
            assertThatThrownBy(() -> tools.ffprobe("test", SHORT, List.of(), Tools::text))
                    .isInstanceOfSatisfying(Tools.Failed.class, e -> assertThat(e.limit()).isTrue());
        }
        var crowded = limited("echo 'max 4' > '" + refused + "'; " + says, refused);
        assertThatThrownBy(() -> crowded.ffmpeg("test", SHORT, List.of())).isInstanceOf(OurFault.class);
        var unlimited = tools(says);
        assertThatThrownBy(() -> unlimited.ffmpeg("test", SHORT, List.of())).as("it has no limit of its own").isInstanceOf(OurFault.class);
    }

    /** With a prlimit that only starts what it is given. */
    private Tools limited(String script, Path refusedThreads) throws IOException {
        tools(script);
        var prlimit = Files.writeString(folder.resolve("prlimit"), "#!/bin/sh\nwhile [ \"$1\" != -- ]; do shift; done\nshift\nexec \"$@\"\n");
        Files.setPosixFilePermissions(prlimit, PosixFilePermissions.fromString("rwx------"));
        var tool = folder.resolve("tool").toString();
        return new Tools(Settings.with(new ProcessingProperties.Media(folder, tool, tool, prlimit.toString(), "")), new SimpleMeterRegistry(),
                refusedThreads);
    }

    /** The same words about what is in the file: decoders use the system's numbers for their own troubles, -1 above all. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "69  | [vist#0:0/msmpeg4v3 @ 0xa] [dec:msmpeg4 @ 0xb] Error submitting packet to decoder: Operation not permitted",
            "69  | [vist#0:0/msmpeg4v3 @ 0xa] [dec:msmpeg4 @ 0xb] Decoding error: Operation not permitted",
            "69  | [aist#0:1/dts @ 0xa] [dec:dca @ 0xb] Error submitting packet to decoder: No space left on device",
            "69  | [aist#0:1/dts @ 0xa] [dec:dca @ 0xb] Error submitting packet to decoder: Resource temporarily unavailable",
            "255 | [in#0 @ 0xa] Error opening input: Operation not permitted",
            "1   | /work/task-1/source: Operation not permitted"})
    void theSameWordsAboutWhatIsInTheFileSayItIsTheFile(int exit, String words) throws IOException {
        var tools = tools("echo '" + words + "' >&2; exit " + exit);
        assertThatThrownBy(() -> tools.ffmpeg("test", SHORT, List.of())).isInstanceOf(Tools.Failed.class);
        assertThatThrownBy(() -> tools.ffprobe("test", SHORT, List.of(), Tools::text)).isInstanceOf(Tools.Failed.class);
    }

    /** When memory runs out, ffmpeg is the first to go, whoever used it: one time says nothing, so it is told apart. */
    @Test
    void beingKilledByOthersSaysNothingAboutTheFileEither() throws IOException {
        var tools = tools("kill -9 $$");
        assertThatThrownBy(() -> tools.ffmpeg("test", SHORT, List.of())).isInstanceOf(Killed.class);
        assertThatThrownBy(() -> tools("exit 127").ffmpeg("test", SHORT, List.of())).isInstanceOf(OurFault.class)
                .isNotInstanceOf(Killed.class);
    }

    /** ffmpeg at the first signal of a limit, and at the fourth, when it didn't come to its end in between. */
    @ParameterizedTest
    @ValueSource(ints = {255, 123, 128 + 24, 128 + 25})
    void aLimitEndsItInSeveralWays(int exit) throws IOException {
        var tools = tools("exit " + exit);
        assertThatThrownBy(() -> tools.ffmpeg("test", SHORT, List.of()))
                .isInstanceOfSatisfying(Tools.Failed.class, e -> assertThat(e.limit()).isTrue());
    }

    /** A file that ends too early is "Input/output error" to ffmpeg as well: only if we can't read it ourselves is it us. */
    @Test
    void anErrorWhileReadingIsOursOnlyIfTheFileCantBeRead() throws IOException {
        var tools = tools("echo 'Error opening input: Input/output error' >&2; exit 251");
        var there = Files.writeString(folder.resolve("there"), "x").toString();
        assertThatThrownBy(() -> tools.ffmpeg("test", SHORT, List.of("-i", there))).isInstanceOf(Tools.Failed.class);
        assertThatThrownBy(() -> tools.ffmpeg("test", SHORT, List.of("-i", folder.toString()))).isInstanceOf(OurFault.class);
    }

    /** The cause comes first, and then whoever depended on it has its say. */
    @Test
    void whatItSaidFirstCounts() throws IOException {
        var more = "; i=0; while [ $i -lt 200 ]; do echo 'Task finished with error code: -22 (Invalid argument)' >&2; i=$((i+1)); done; exit 69";
        var memory = tools("echo '[vf#0:0 @ 0xa] Error while filtering: Cannot allocate memory' >&2" + more);
        assertThatThrownBy(() -> memory.ffmpeg("test", SHORT, List.of()))
                .isInstanceOfSatisfying(Tools.Failed.class, e -> assertThat(e.limit()).isTrue());
        var disk = tools("echo 'av_interleaved_write_frame(): No space left on device' >&2" + more);
        assertThatThrownBy(() -> disk.ffmpeg("test", SHORT, List.of())).isInstanceOf(OurFault.class);
        var cut = tools("echo '[mov,mp4 @ 0xa] stream 0, offset 0x1: partial file' >&2" + more.replace("exit 69", "exit 0"));
        assertThat(cut.ffmpeg("test", SHORT, List.of())).contains("partial file").hasSizeLessThan(5_000);
    }

    /** One line without an end isn't kept in memory either. */
    @Test
    void aLineWithoutAnEnd() throws IOException {
        var tools = tools("/usr/bin/head -c 50000000 /dev/zero >&2; echo ' Cannot allocate memory' >&2; exit 69");
        assertThatThrownBy(() -> tools.ffmpeg("test", SHORT, List.of())).isInstanceOf(Tools.Failed.class);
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
