package com.engineeringwithspringboot.showcase.dashboard.exec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.dashboard.FakeShowcase;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ProcessRunnerTest {

    private final FakeShowcase fake = FakeShowcase.create();
    private final ProcessRunner runner = new ProcessRunner(new Executables(fake.properties()), fake.properties());

    /** A script that starts a child (a sleep, in the background) and then sleeps itself; both write their pid. */
    private Command sleeper(Duration timeout) throws Exception {
        var script = fake.base.resolve("sleeper.sh");
        Files.writeString(script, """
                #!/usr/bin/env bash
                sleep 300 &
                echo $! > %1$s/child.pid
                echo $$ > %1$s/parent.pid
                echo started
                sleep 300
                """.formatted(fake.state));
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));
        return new Command(List.of(script.toString()), fake.base, timeout, List.of("sleeper.sh"));
    }

    private long pid(String file) throws Exception {
        for (int i = 0; i < 100 && !Files.exists(fake.state.resolve(file)); i++) {
            Thread.sleep(50);
        }
        return Long.parseLong(Files.readString(fake.state.resolve(file)).strip());
    }

    @Test
    void aCommandThatOutlivesItsTimeoutIsStoppedWithEverythingItStarted() throws Exception {
        var lines = Collections.synchronizedList(new ArrayList<String>());
        var outcome = runner.stream(sleeper(Duration.ofSeconds(2)), lines::add, new ProcessRunner.Control());

        assertThat(outcome.timedOut()).isTrue();
        assertThat(outcome.exitCode()).isNull();
        assertThat(outcome.succeeded()).isFalse();
        assertThat(lines).contains("started").anyMatch(l -> l.startsWith("timed out after 2 s"));
        assertThat(ProcessHandle.of(pid("child.pid")).map(ProcessHandle::isAlive).orElse(false)).isFalse();
        assertThat(ProcessHandle.of(pid("parent.pid")).map(ProcessHandle::isAlive).orElse(false)).isFalse();
    }

    @Test
    void cancelStopsTheWholeTree() throws Exception {
        var control = new ProcessRunner.Control();
        var command = sleeper(Duration.ofMinutes(5));
        var result = new ProcessRunner.Outcome[1];
        var thread = Thread.ofVirtual().start(() -> result[0] = runner.stream(command, l -> { }, control));
        var child = pid("child.pid");
        runner.cancel(control);
        thread.join(Duration.ofSeconds(20));

        assertThat(result[0].cancelled()).isTrue();
        assertThat(ProcessHandle.of(child).map(ProcessHandle::isAlive).orElse(false)).isFalse();
    }

    private Command script(String name, String body, Duration timeout) throws Exception {
        var script = fake.base.resolve(name);
        Files.writeString(script, "#!/usr/bin/env bash\n" + body.formatted(fake.state));
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));
        return new Command(List.of(script.toString()), fake.base, timeout, List.of(name));
    }

    private static boolean alive(long pid) {
        return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
    }

    /** A helper the script backgrounds from a subshell is reparented at once: it is no descendant, but still stopped. */
    @Test
    void aReparentedHelperIsStoppedToo() throws Exception {
        var command = script("orphaner.sh", """
                ( sleep 300 & echo $! > %1$s/orphan.pid )
                echo started
                sleep 300
                """, Duration.ofSeconds(2));
        var outcome = runner.stream(command, l -> { }, new ProcessRunner.Control());

        assertThat(outcome.timedOut()).isTrue();
        var orphan = pid("orphan.pid");
        for (int i = 0; i < 20 && alive(orphan); i++) {
            Thread.sleep(100);
        }
        assertThat(alive(orphan)).as("the reparented helper").isFalse();
    }

    /** Cancel returns at once, but the run is over only when what it started is gone (here, after its grace period). */
    @Test
    void aCancelledRunEndsOnlyOnceItsTreeIsGone() throws Exception {
        var command = script("stubborn.sh", """
                ( trap '' TERM; sleep 300 ) >/dev/null 2>&1 &
                echo $! > %1$s/stubborn.pid
                echo started
                sleep 300
                """, Duration.ofMinutes(5));
        var control = new ProcessRunner.Control();
        var result = new ProcessRunner.Outcome[1];
        var thread = Thread.ofVirtual().start(() -> result[0] = runner.stream(command, l -> { }, control));
        var stubborn = pid("stubborn.pid");
        runner.cancel(control);
        thread.join(Duration.ofSeconds(30));

        assertThat(result[0].cancelled()).isTrue();
        assertThat(alive(stubborn)).as("the child that ignores SIGTERM, when the run returns").isFalse();
    }

    /** Without perl, or without an external kill, no command could be contained: there is no runner, so no dashboard. */
    @ParameterizedTest
    @CsvSource({"perl, kill", "kill, perl"})
    void itRefusesToExistWithoutEachToolTheProcessGroupNeeds(String missing, String present) throws Exception {
        var tools = Files.createDirectories(fake.base.resolve("only-" + present));
        Files.createSymbolicLink(tools.resolve(present), new Executables(fake.properties()).resolve(present));
        var executables = new Executables(fake.properties(), tools.toString());

        assertThatThrownBy(() -> new ProcessRunner(executables, fake.properties()))
                .isInstanceOf(IllegalStateException.class).hasMessageStartingWith(missing + " is not on the PATH");
    }

    /** A signal kill couldn't deliver is not taken for success: the command's output says what isn't confirmed. */
    @Test
    void aFailedGroupSignalIsReported() throws Exception {
        script("bin/kill", "echo 'kill: Operation not permitted'; exit 1\n", Duration.ZERO);
        var broken = new ProcessRunner(new Executables(fake.properties()), fake.properties());
        var lines = Collections.synchronizedList(new ArrayList<String>());
        var control = new ProcessRunner.Control();
        var outcome = broken.stream(script("waits.sh", "echo started\nsleep 300\n", Duration.ofMinutes(5)), line -> {
            lines.add(line);
            if (line.equals("started")) {
                broken.cancel(control);
            }
        }, control);

        assertThat(outcome.cancelled()).isTrue();
        assertThat(lines).last().asString().startsWith("could not confirm that everything this command started is stopped")
                .contains("Operation not permitted");
    }

    /**
     * The outcome and the control close in one step. A cancel from the last line of output comes before it: it counts,
     * and is waited for. One after it is refused: the command's leftover is not touched while the cleanup runs.
     */
    @Test
    void aCancelCountsOnlyUntilTheOutcomeIsDecided() throws Exception {
        var early = new ProcessRunner.Control();
        var accepted = new boolean[1];
        var outcome = runner.stream(script("ends.sh", "echo last\n", Duration.ofMinutes(1)),
                line -> accepted[0] = runner.cancel(early), early);
        assertThat(accepted[0]).isTrue();
        assertThat(outcome.cancelled()).isTrue();

        var late = new ProcessRunner.Control();
        var failed = runner.stream(script("leaves.sh", """
                sleep 300 >/dev/null 2>&1 &
                echo $! > %1$s/leftover.pid
                exit 1
                """, Duration.ofMinutes(1)), l -> { }, late);
        var leftover = ProcessHandle.of(pid("leftover.pid")).orElseThrow();
        try {
            assertThat(failed.cancelled()).isFalse();
            assertThat(runner.cancel(late)).isFalse();
            runner.stopNow(late);
            assertThat(late.cancelled()).isFalse();
            assertThat(leftover.isAlive()).isTrue();
        } finally {
            leftover.destroyForcibly();
        }
    }

    @Test
    void stopNowWaitsForTheTree() throws Exception {
        var control = new ProcessRunner.Control();
        var command = sleeper(Duration.ofMinutes(5));
        Thread.ofVirtual().start(() -> runner.stream(command, l -> { }, control));
        var child = pid("child.pid");
        var parent = pid("parent.pid");
        runner.stopNow(control);

        assertThat(alive(child)).isFalse();
        assertThat(alive(parent)).isFalse();
    }

    /** More output than a probe keeps: drained, its exit code kept, but never reported as a complete answer. */
    @Test
    void aProbeWhoseOutputIsCutIsNotOk() throws Exception {
        var command = script("big.sh", """
                head -c 5000000 /dev/zero | tr '\\0' 'a'
                """, Duration.ofSeconds(20));
        var captured = runner.capture(command);

        assertThat(captured.exitCode()).isZero();
        assertThat(captured.truncated()).isTrue();
        assertThat(captured.ok()).isFalse();
        assertThat(captured.out()).hasSize(4 * 1024 * 1024);
    }

    @Test
    void exitCodesAndOutputAreReported() {
        var lines = new ArrayList<String>();
        var outcome = runner.stream(new Command(List.of(fake.bin.resolve("docker").toString(), "images"), fake.base,
                Duration.ofSeconds(10), List.of("docker", "images")), lines::add, new ProcessRunner.Control());
        assertThat(outcome.succeeded()).isTrue();
        assertThat(lines).containsExactly("showcase-webhooks/gateway", "postgres");

        fake.set("docker-down", true);
        var info = runner.capture(new Command(List.of(fake.bin.resolve("docker").toString(), "info"), fake.base,
                Duration.ofSeconds(10), List.of("docker", "info")));
        assertThat(info.ok()).isFalse();
        assertThat(info.err()).contains("Cannot connect");
    }

    @Test
    void longLinesAreCutAndColourCodesRemoved() {
        var lines = ProcessRunner.lines("\u001B[1mbold\u001B[0m\r\n" + "x".repeat(20_000) + "\nlast");
        assertThat(lines).hasSize(3);
        assertThat(lines.get(0)).isEqualTo("bold");
        assertThat(lines.get(1)).startsWith("xxxx").endsWith("(line cut at 8 KB)").hasSizeLessThan(8 * 1024 + 40);
        assertThat(lines.get(2)).isEqualTo("last");
    }
}
