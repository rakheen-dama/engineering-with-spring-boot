package com.engineeringwithspringboot.showcase.dashboard.actions;

import com.engineeringwithspringboot.showcase.dashboard.exec.Env;
import com.engineeringwithspringboot.showcase.dashboard.exec.ProcessRunner;
import com.fasterxml.jackson.annotation.JsonValue;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

/** One action the dashboard ran (Start, Stop, Reset, Platform up/down): what, its state and its output. */
public final class Action {

    public enum State {
        RUNNING, SUCCEEDED, FAILED, TIMED_OUT, CANCELLED;

        @JsonValue
        public String key() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }
    }

    /** The cleanup after a failed start: the commands it ran and how the stop ended. */
    public record Cleanup(List<String> commands, Integer exitCode) {
    }

    /** How it ended, published in one write so a reader never sees a state without its exit code or end time. */
    record End(State state, Integer exitCode, Cleanup cleanup, Instant endedAt) {
    }

    /** What the API shows. {@code output} only in the detail view. */
    public record View(String id, String app, Env env, String verb, String command, String cwd, Instant startedAt,
                       Instant endedAt, Long durationMs, State state, Integer exitCode, Cleanup cleanup,
                       List<Output.Line> output, Long droppedLines) {
    }

    final String id;
    final String app;
    final Env env;
    final String verb;
    final String command;
    final String cwd;
    final Instant startedAt = Instant.now();
    final Output output;
    final ProcessRunner.Control control = new ProcessRunner.Control();
    private volatile End end;

    Action(String id, String app, Env env, String verb, String command, String cwd, int outputCap) {
        this.id = id;
        this.app = app;
        this.env = env;
        this.verb = verb;
        this.command = command;
        this.cwd = cwd;
        this.output = new Output(outputCap);
    }

    public String id() {
        return id;
    }

    public Output output() {
        return output;
    }

    public State state() {
        var e = end;
        return e == null ? State.RUNNING : e.state();
    }

    End end() {
        return end;
    }

    void end(End end) {
        this.end = end;
    }

    public String describe() {
        return verb + (app == null ? "" : " " + app) + (env == null ? "" : " (" + env.key() + ")");
    }

    public View view(boolean withOutput) {
        var e = this.end;       // read once: state, exit code, cleanup and end time all come from the same moment
        Long duration = Duration.between(startedAt, e == null ? Instant.now() : e.endedAt()).toMillis();
        var snapshot = withOutput ? output.snapshot() : null;
        return new View(id, app, env, verb, command, cwd, startedAt, e == null ? null : e.endedAt(), duration,
                e == null ? State.RUNNING : e.state(), e == null ? null : e.exitCode(), e == null ? null : e.cleanup(),
                snapshot == null ? null : snapshot.lines(), snapshot == null ? null : snapshot.dropped());
    }
}
