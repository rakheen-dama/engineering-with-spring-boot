package com.engineeringwithspringboot.showcase.dashboard.actions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.dashboard.ApiException;
import com.engineeringwithspringboot.showcase.dashboard.FakeShowcase;
import com.engineeringwithspringboot.showcase.dashboard.catalog.ShowcaseRoot;
import com.engineeringwithspringboot.showcase.dashboard.exec.Command;
import com.engineeringwithspringboot.showcase.dashboard.exec.CommandLog;
import com.engineeringwithspringboot.showcase.dashboard.exec.Env;
import com.engineeringwithspringboot.showcase.dashboard.exec.Executables;
import com.engineeringwithspringboot.showcase.dashboard.exec.ProcessRunner;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class ActionsTest {

    private final FakeShowcase fake = FakeShowcase.create();
    private final ProcessRunner runner = new ProcessRunner(new Executables(fake.properties()), fake.properties());
    private final Actions actions = new Actions(runner, new CommandLog(), new ShowcaseRoot(fake.properties()),
            fake.properties());

    private long pid(String file) throws Exception {
        for (int i = 0; i < 100 && !Files.exists(fake.state.resolve(file)); i++) {
            Thread.sleep(50);
        }
        return Long.parseLong(Files.readString(fake.state.resolve(file)).strip());
    }

    private static boolean alive(long pid) {
        return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
    }

    /** Stopping the dashboard mid-action stops the action's command and what it started before the JVM goes. */
    @Test
    void shuttingDownStopsTheRunningActionsTree() throws Exception {
        var script = fake.base.resolve("long-up.sh");
        Files.writeString(script, """
                #!/usr/bin/env bash
                sleep 300 &
                echo $! > %1$s/child.pid
                echo $$ > %1$s/parent.pid
                sleep 300
                """.formatted(fake.state));
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));
        var command = new Command(List.of(script.toString()), fake.base, Duration.ofMinutes(5), List.of("long-up.sh"));
        var action = actions.start(() -> Actions.Plan.of("webhooks", Env.LOCAL, "start", command));
        var child = pid("child.pid");
        var parent = pid("parent.pid");

        actions.shutdown();

        assertThat(alive(child)).isFalse();
        assertThat(alive(parent)).isFalse();
        for (int i = 0; i < 50 && action.state() == Action.State.RUNNING; i++) {
            Thread.sleep(100);
        }
        assertThat(action.state()).isEqualTo(Action.State.CANCELLED);
        var view = action.view(false);
        assertThat(view.endedAt()).isNotNull();
        assertThat(view.state().key()).isEqualTo("cancelled");
    }

    private Command script(String name, String body) throws Exception {
        var script = fake.base.resolve(name);
        Files.writeString(script, "#!/usr/bin/env bash\n" + body.formatted(fake.state));
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));
        return new Command(List.of(script.toString()), fake.base, Duration.ofMinutes(5), List.of(name));
    }

    /**
     * A failed start's cleanup is a phase of the action too: a shutdown during it stops the cleanup command that is
     * running (not the main one, already over), and no further phase begins.
     */
    @Test
    void shuttingDownDuringCleanupStopsTheCleanupAndStartsNoOtherPhase() throws Exception {
        var main = script("failing-up.sh", "echo starting; exit 1\n");
        var logs = script("slow-logs.sh", """
                sleep 300 &
                echo $! > %1$s/logs-child.pid
                echo $$ > %1$s/logs.pid
                sleep 300
                """);
        var down = script("down.sh", "touch %1$s/down-ran\n");
        var action = actions.start(() -> new Actions.Plan("webhooks", Env.LOCAL, "start", main, logs, down, false));
        var logsChild = pid("logs-child.pid");
        var logsParent = pid("logs.pid");

        actions.shutdown();

        assertThat(alive(logsChild)).as("the cleanup's child").isFalse();
        assertThat(alive(logsParent)).as("the cleanup command").isFalse();
        assertThat(action.state()).isNotEqualTo(Action.State.RUNNING);
        assertThat(fake.state.resolve("down-ran")).as("no phase after the shutdown").doesNotExist();
    }

    /** The main command is over and its cleanup runs: a cancel now is refused, and the cleanup runs to its end. */
    @Test
    void aCancelDuringTheCleanupIsRefusedAndChangesNothing() throws Exception {
        var gate = fake.state.resolve("gate");
        assertThat(new ProcessBuilder("mkfifo", gate.toString()).start().waitFor()).isZero();
        var main = script("failing-up.sh", "exit 1\n");
        var logs = script("gated-logs.sh", "echo in the cleanup\nread -r _ < %1$s/gate\n");
        var down = script("down.sh", "touch %1$s/down-ran\n");
        var inCleanup = new CountDownLatch(1);
        var over = new CountDownLatch(1);
        var action = actions.start(() -> new Actions.Plan("webhooks", Env.LOCAL, "start", main, logs, down, false));
        var sofar = action.output().follow(new Output.Listener() {
            @Override
            public void line(Output.Line line) {
                if (line.text().equals("in the cleanup")) {
                    inCleanup.countDown();
                }
            }

            @Override
            public void end() {
                over.countDown();
            }
        });
        if (sofar.lines().stream().noneMatch(l -> l.text().equals("in the cleanup"))) {
            assertThat(inCleanup.await(20, TimeUnit.SECONDS)).isTrue();
        }

        assertThatThrownBy(() -> actions.cancel(action)).isInstanceOf(ApiException.class)
                .hasMessageContaining("can't be cancelled any more");
        Files.writeString(gate, "go\n");

        assertThat(over.await(20, TimeUnit.SECONDS)).isTrue();
        assertThat(action.state()).isEqualTo(Action.State.FAILED);
        assertThat(fake.state.resolve("down-ran")).exists();
    }

    /** Keys are the same on every host (a Turkish default locale lower-cases I to a dotless ı). */
    @Test
    void stateKeysDoNotDependOnTheLocale() {
        var saved = java.util.Locale.getDefault();
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"));
            assertThat(Action.State.RUNNING.key()).isEqualTo("running");
            assertThat(Action.State.TIMED_OUT.key()).isEqualTo("timed-out");
        } finally {
            java.util.Locale.setDefault(saved);
        }
    }
}
