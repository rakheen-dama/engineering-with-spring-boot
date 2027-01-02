package com.engineeringwithspringboot.showcase.instagram.e2e;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * samples.py (contracts/README.md, "Samples") against a stand-in for the app: only an app that nobody has used gets samples, each once,
 * however often a run breaks off; and the last line always says how it ended. ffmpeg is a stand-in too. Needs python3.
 */
class SamplesTest {

    private static final int SAMPLES = 9;

    @TempDir
    Path folder;

    private final StandIn app = new StandIn();
    private final Map<Process, Path> outputs = new HashMap<>();

    /** In docker's place: 6 MB that only depend on what is asked for, and a line in a list. */
    @BeforeEach
    void ffmpeg() throws IOException {
        var script = Files.writeString(folder.resolve("docker"), """
                #!/bin/sh
                echo run >> "%s/made"
                printf '%%s' "$*"
                head -c 6000000 /dev/zero
                """.formatted(folder));
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    @AfterEach
    void stop() {
        outputs.keySet().forEach(Process::destroyForcibly);      // one that still waits would keep the next from beginning
        app.close();
    }

    @Test
    void anUnusedAppGetsPostsThenFollowsAndNothingASecondTime() throws Exception {
        assertEnded(samples(), 0, "done: 9 of 9 are posted");

        assertThat(app.drafts.values()).hasSize(SAMPLES).allSatisfy(draft -> {
            assertThat(draft.status).isEqualTo("posted");
            assertThat(draft.whole()).isTrue();
        });
        assertThat(app.follows).hasSize(9).contains("ana>the-gallery").doesNotContain("ana>dan");
        assertThat(app.changes.subList(app.changes.size() - 9, app.changes.size())).as("the follows come last").allMatch(c -> c.startsWith("follow "));
        assertThat(app.toldTheDoorWho).isFalse();

        int changes = app.changes.size();
        assertEnded(samples(), 0, "nothing to do");
        assertThat(app.changes).hasSize(changes);
    }

    @Test
    void whoeverUsesTheAppIsLeftAlone() throws Exception {
        var uses = List.<Runnable>of(() -> app.follows.add("dan>ben"), () -> app.post("dan"), () -> app.announce("ben", "a-key-of-bens-own", 10),
                () -> app.revision = 1);                         // somebody followed, and unfollowed again
        for (var use : uses) {
            app.reset();
            use.run();
            var follows = List.copyOf(app.follows);

            assertEnded(samples(), 0, "nothing to do");

            assertThat(app.changes).isEmpty();
            assertThat(app.follows).containsExactlyElementsOf(follows);
        }
        assertThat(folder.resolve("made")).doesNotExist();
    }

    /** They had the app to themselves when it began, and not when it would have followed. */
    @Test
    void whoeverBeginsToUseItMeanwhileIsLeftAloneToo() throws Exception {
        app.whenPosted = posted -> {
            if (posted == SAMPLES) {
                app.follows.add("ana>dan");
            }
        };

        assertEnded(samples(), 0, "nothing to do");

        assertThat(app.follows).containsExactly("ana>dan");
    }

    @Test
    void aRunThatTheDoorStoppedGoesOn() throws Exception {
        for (int i = 0; i < 2; i++) {
            app.doorRefusesAfter = 3;                            // the first sample's two parts, and one of the second's
            var refused = samples();
            assertEnded(refused, 1, "given up");
            assertThat(refused.output).doesNotContain("SIGNATURE");
        }
        app.doorRefusesAfter = Integer.MAX_VALUE;
        int parts = app.partsTaken;

        assertEnded(samples(), 0, "done: 9 of 9 are posted");

        assertThat(app.drafts).hasSize(SAMPLES);
        assertThat(app.posts).hasSize(SAMPLES);
        assertThat(app.partsTaken - parts).as("only what was missing").isLessThan(SAMPLES * 2 - 3);
    }

    /** `up`, `down` and `up` again while everything waits for processing. */
    @Test
    void aRunThatWasKilledWhileItWaitedGoesOn() throws Exception {
        app.processes = false;
        var first = start(600);
        app.await(() -> app.drafts.size() == SAMPLES && app.drafts.values().stream().allMatch(d -> d.status.equals("processing")));
        first.destroy();                                         // SIGTERM, as a session's end
        assertEnded(ended(first), 1, "given up");
        assertThat(app.follows).isEmpty();
        long made = Files.lines(folder.resolve("made")).count();

        app.processes = true;
        assertEnded(samples(), 0, "done: 9 of 9 are posted");

        assertThat(app.drafts).hasSize(SAMPLES);
        assertThat(app.follows).hasSize(9);
        assertThat(Files.lines(folder.resolve("made")).count()).as("nothing was made again").isEqualTo(made);
    }

    /** One limit for the whole run, not one for each draft. */
    @Test
    void itWaitsOnceForAll() throws Exception {
        app.processes = false;
        var run = start(8);

        assertThat(run.waitFor(40, TimeUnit.SECONDS)).isTrue();

        assertEnded(ended(run), 1, "given up");
    }

    @Test
    void anAnswerThatBreaksOffIsNotATraceback() throws Exception {
        app.breaksOff = true;
        assertEnded(samples(), 1, "given up");

        app.close();
        assertEnded(samples(), 1, "given up");                    // and one that never comes
    }

    private record Run(int exit, String output) {
    }

    private static void assertEnded(Run run, int exit, String how) {
        assertThat(run.output).doesNotContain("Traceback");
        assertThat(run.output.lines().toList().getLast()).as(run.output).startsWith("samples: " + how);
        assertThat(run.exit).as(run.output).isEqualTo(exit);
    }

    private Run samples() throws Exception {
        return ended(start(60));
    }

    private Process start(int seconds) throws IOException {
        var run = new ProcessBuilder("python3", "-I", Path.of("..", "samples.py").toString()).redirectErrorStream(true)
                .redirectOutput(Files.createTempFile(folder, "run", ".log").toFile());
        run.environment().putAll(Map.of("SAMPLES_APP", app.url(), "SAMPLES_SECONDS", String.valueOf(seconds),
                "PATH", folder + ":" + System.getenv("PATH")));
        var process = run.start();
        outputs.put(process, run.redirectOutput().file().toPath());
        return process;
    }

    private Run ended(Process process) throws Exception {
        if (!process.waitFor(90, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("it never ended");
        }
        return new Run(process.exitValue(), Files.readString(outputs.get(process), UTF_8));
    }
}
