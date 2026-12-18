package com.engineeringwithspringboot.showcase.dashboard.exec;

import com.engineeringwithspringboot.showcase.dashboard.DashboardProperties;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Runs a {@link Command} with ProcessBuilder (no shell) and the dashboard's PATH. Output is read line by line (each
 * line capped at 8 KB, colour codes removed); a command that outlives its timeout, or is cancelled, has its whole
 * process tree stopped: SIGTERM, then SIGKILL to whatever is left after {@code dashboard.kill-grace}.
 *
 * <p>"Its whole tree" includes children that were reparented (a script that backgrounds a helper and exits): every
 * command starts in a process group of its own ({@code perl -e 'setpgrp; exec @ARGV'}, the argv passed unchanged, no
 * shell), and the stop signals the group as well as every descendant still known. Without perl it runs directly and
 * only descendants are signalled. A process that leaves the group on purpose ({@code setsid}) is out of reach.
 */
@Component
public class ProcessRunner {

    public static final int MAX_LINE = 8 * 1024;
    private static final int MAX_CAPTURE = 4 * 1024 * 1024;
    private static final Pattern ANSI = Pattern.compile("\u001B\\[[0-9;?]*[A-Za-z]");

    /** How a command ended. {@code exitCode} is null when it was stopped (timeout or cancel) before it exited. */
    public record Outcome(Integer exitCode, boolean timedOut, boolean cancelled, Duration duration) {

        public boolean succeeded() {
            return exitCode != null && exitCode == 0 && !timedOut && !cancelled;
        }
    }

    /**
     * A probe's result: its exit code and what it printed. Output past {@code MAX_CAPTURE} is drained but not kept:
     * {@code truncated}, and then not {@link #ok()}: a cut JSON document must never be parsed as the whole answer.
     */
    public record Captured(Integer exitCode, String out, String err, boolean timedOut, Duration duration,
                           boolean truncated) {

        public boolean ok() {
            return exitCode != null && exitCode == 0 && !timedOut && !truncated;
        }
    }

    /**
     * Lets a caller stop a running command (an action's Cancel). Its fields change together under its lock: once it
     * is both cancelled and started, the one stop of its tree has been started, so {@link #stream} can never see
     * "cancelled" without the stop it has to wait for.
     */
    public static final class Control {
        private Started started;
        private boolean cancelled;
        private Thread stopping;

        public synchronized boolean cancelled() {
            return cancelled;
        }
    }

    /** A started command: the process, and whether it leads a process group of its own. */
    private record Started(Process process, boolean grouped) {
    }

    private final Executables executables;
    private final Duration killGrace;

    public ProcessRunner(Executables executables, DashboardProperties properties) {
        this.executables = executables;
        this.killGrace = properties.killGrace();
        if (executables.find("perl").isEmpty() || executables.find("kill").isEmpty()) {
            // run.sh refuses to start without them; this is for a dashboard started some other way
            LoggerFactory.getLogger(ProcessRunner.class).warn("perl or an external kill is not on the PATH: commands "
                    + "run without a process group of their own, and a helper they leave behind can't be stopped");
        }
    }

    /** Runs a command, handing each output line (stdout and stderr merged) to {@code lines} as it arrives. */
    public Outcome stream(Command command, Consumer<String> lines, Control control) {
        var started = System.nanoTime();
        Started run;
        try {
            run = start(command, true);
        } catch (IOException e) {
            lines.accept("could not start " + command.displayLine() + ": " + e.getMessage());
            return new Outcome(127, false, false, since(started));
        }
        var process = run.process();
        synchronized (control) {
            control.started = run;
            startStopping(control);         // cancelled before it started: stop it now
        }
        var reader = Thread.ofVirtual().start(() -> readLines(process.getInputStream(), lines));
        var timedOut = !waitFor(process, command.timeout());
        if (timedOut) {
            lines.accept("timed out after " + human(command.timeout()) + ": stopping it and everything it started");
            killTree(run);
        }
        finishReader(reader, process.getInputStream());
        boolean cancelled;
        Thread stopping;
        synchronized (control) {
            cancelled = control.cancelled;
            stopping = control.stopping;
        }
        if (cancelled) {
            await(stopping);        // the command exits on SIGTERM; what it started may still be in its grace period
        }
        var exit = process.isAlive() ? null : process.exitValue();
        var stopped = timedOut || cancelled;
        return new Outcome(stopped ? null : exit, timedOut, cancelled, since(started));
    }

    /**
     * Stops a running command's whole tree (Cancel) without blocking the caller; {@link #stream} returns only once
     * that stop has finished, so a cancelled start is cleaned up after everything it started is gone.
     */
    public void cancel(Control control) {
        synchronized (control) {
            control.cancelled = true;
            startStopping(control);
        }
    }

    /** Stops a running command's whole tree and waits for it (the dashboard shutting down). */
    public void stopNow(Control control) {
        Thread stopping;
        synchronized (control) {
            control.cancelled = true;
            startStopping(control);
            stopping = control.stopping;
        }
        await(stopping);
    }

    /** Under the control's lock: starts the one stop of the tree once the control is cancelled and started. */
    private void startStopping(Control control) {
        if (control.cancelled && control.started != null && control.stopping == null) {
            var run = control.started;
            control.stopping = Thread.ofVirtual().start(() -> killTree(run));
        }
    }

    private void await(Thread stopping) {
        if (stopping == null) {
            return;
        }
        try {
            stopping.join(killGrace.plusSeconds(15));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Runs a short read-only command and returns what it printed. */
    public Captured capture(Command command) {
        var started = System.nanoTime();
        Started run;
        try {
            run = start(command, false);
        } catch (IOException e) {
            return new Captured(127, "", e.getMessage(), false, since(started), false);
        }
        var process = run.process();
        var out = new StringBuilder();
        var err = new StringBuilder();
        var outCut = new boolean[1];
        var outReader = Thread.ofVirtual().start(() -> outCut[0] = drain(process.getInputStream(), out, MAX_CAPTURE));
        var errReader = Thread.ofVirtual().start(() -> drain(process.getErrorStream(), err, 64 * 1024));
        var timedOut = !waitFor(process, command.timeout());
        if (timedOut) {
            killTree(run);
        }
        finishReader(outReader, process.getInputStream());
        finishReader(errReader, process.getErrorStream());
        Integer exit = process.isAlive() || timedOut ? null : process.exitValue();
        return new Captured(exit, out.toString(), err.toString().strip(), timedOut, since(started), outCut[0]);
    }

    private Started start(Command command, boolean mergeErrors) throws IOException {
        var perl = executables.find("perl");
        var argv = new ArrayList<String>();
        if (perl.isPresent()) {
            // A process group of its own, then exec the command itself: the argv is passed as a list, never parsed.
            argv.addAll(List.of(perl.get().toString(), "-e", "setpgrp(0, 0); exec { $ARGV[0] } @ARGV or die \"exec: $!\\n\"", "--"));
        }
        argv.addAll(command.argv());
        var builder = new ProcessBuilder(argv).directory(command.cwd().toFile()).redirectErrorStream(mergeErrors);
        builder.environment().put("PATH", executables.pathValue());
        builder.redirectInput(ProcessBuilder.Redirect.from(new java.io.File("/dev/null")));
        return new Started(builder.start(), perl.isPresent());
    }

    /**
     * SIGTERM to the command's process group, the process and every descendant; SIGKILL to whatever is still alive
     * after the grace period. Descendants are looked up again before the SIGKILL (one may have started since).
     */
    void killTree(Started run) {
        var process = run.process();
        var tree = new ArrayList<ProcessHandle>(process.descendants().toList());
        tree.add(process.toHandle());
        signalGroup(run, "TERM");
        tree.forEach(ProcessHandle::destroy);
        var deadline = System.nanoTime() + killGrace.toNanos();
        while (System.nanoTime() < deadline && (tree.stream().anyMatch(ProcessHandle::isAlive) || groupAlive(run))) {
            sleep(100);
        }
        var left = new ArrayList<ProcessHandle>(process.descendants().toList());
        left.addAll(tree);
        signalGroup(run, "KILL");
        left.stream().filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly);
        waitFor(process, Duration.ofSeconds(5));
        // and every process known to be in the tree is gone before the stop counts as done
        var until = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (System.nanoTime() < until && (left.stream().anyMatch(ProcessHandle::isAlive) || groupAlive(run))) {
            sleep(50);
        }
    }

    /** {@code kill -<signal> -- -<pgid>}: the group outlives its leader, so it is signalled by number. */
    private boolean signalGroup(Started run, String signal) {
        if (!run.grouped()) {
            return false;
        }
        var kill = executables.find("kill");
        if (kill.isEmpty()) {
            return false;
        }
        try {
            var p = new ProcessBuilder(kill.get().toString(), "-" + signal, "--", "-" + run.process().pid())
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            return p.waitFor(5, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Signal 0 to the group: succeeds while any member is alive. */
    private boolean groupAlive(Started run) {
        return signalGroup(run, "0");
    }

    private static boolean waitFor(Process process, Duration timeout) {
        try {
            return process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * A grandchild that outlives its parent (say, a daemon) can keep the pipe open; don't wait for it forever: close
     * the stream, which ends the reader.
     */
    private static void finishReader(Thread reader, InputStream stream) {
        try {
            if (!reader.join(Duration.ofSeconds(2))) {
                stream.close();
                reader.join(Duration.ofSeconds(2));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
            // closing to unblock the reader; nothing else to do
        }
    }

    static void readLines(InputStream stream, Consumer<String> lines) {
        try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            var line = new StringBuilder();
            var truncated = false;
            var buffer = new char[4096];
            int n;
            while ((n = reader.read(buffer)) != -1) {
                for (int i = 0; i < n; i++) {
                    var c = buffer[i];
                    if (c == '\n') {
                        lines.accept(clean(line, truncated));
                        line.setLength(0);
                        truncated = false;
                    } else if (c != '\r') {
                        if (line.length() < MAX_LINE) {
                            line.append(c);
                        } else {
                            truncated = true;
                        }
                    }
                }
            }
            if (!line.isEmpty()) {
                lines.accept(clean(line, truncated));
            }
        } catch (IOException e) {
            // the stream was closed (the process was stopped, or a reader gave up waiting): the output ends here
        }
    }

    private static String clean(StringBuilder line, boolean truncated) {
        var text = ANSI.matcher(line).replaceAll("");
        return truncated ? text + " … (line cut at 8 KB)" : text;
    }

    /** Reads the stream to its end (so the process never blocks on a full pipe); true when more came than fits. */
    private static boolean drain(InputStream stream, StringBuilder sink, int cap) {
        var cut = false;
        try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            var buffer = new char[8192];
            int n;
            while ((n = reader.read(buffer)) != -1) {
                var room = cap - sink.length();
                if (n > room) {
                    cut = true;
                }
                if (room > 0) {
                    sink.append(buffer, 0, Math.min(n, room));
                }
            }
        } catch (IOException e) {
            // closed while reading: keep what arrived
        }
        return cut;
    }

    private static Duration since(long startedNanos) {
        return Duration.ofNanos(System.nanoTime() - startedNanos);
    }

    static String human(Duration d) {
        return d.toMinutes() > 0 ? d.toMinutes() + " min" : d.toSeconds() + " s";
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** For tests and diagnostics. */
    static List<String> lines(String text) {
        var result = new ArrayList<String>();
        readLines(new java.io.ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), result::add);
        return result;
    }
}
