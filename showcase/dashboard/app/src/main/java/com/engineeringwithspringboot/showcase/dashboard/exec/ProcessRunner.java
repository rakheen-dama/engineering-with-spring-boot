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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Runs a {@link Command} with ProcessBuilder (no shell) and the dashboard's PATH. Output is read line by line (each
 * line capped at 8 KB, colour codes removed); a command that outlives its timeout, or is cancelled, has its whole
 * process tree stopped: SIGTERM, then SIGKILL to whatever is left after {@code dashboard.kill-grace}.
 *
 * <p>"Its whole tree" includes children that were reparented (a script that backgrounds a helper and exits): every
 * command starts in a process group of its own ({@code perl -e 'setpgrp or die; exec @ARGV'}, the argv passed
 * unchanged, no shell), and the stop signals the group as well as every descendant still known. Nothing runs without
 * that: the dashboard refuses to start when perl or an external kill is missing, and a command whose group can't be
 * made is not executed. A stop that can't confirm the group is gone says so, in the command's output and the log. A
 * process that leaves the group on purpose ({@code setsid}) is out of reach.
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
     * "cancelled" without the stop it has to wait for. {@code stream} closes it in the same step in which it reads
     * whether it was cancelled: a cancel either comes before that and is waited for, or after it and does nothing.
     */
    public static final class Control {
        private Process started;
        private boolean cancelled;
        private boolean closed;
        private Thread stopping;
        private volatile String problem;

        public synchronized boolean cancelled() {
            return cancelled;
        }
    }

    /** What became of a signal to a group: delivered, no such group (it is gone), or failed ({@code error}). */
    private record Signalled(boolean gone, String error) {
    }

    private static final Logger log = LoggerFactory.getLogger(ProcessRunner.class);

    private final Executables executables;
    private final Duration killGrace;
    private final String perl;
    private final String kill;

    public ProcessRunner(Executables executables, DashboardProperties properties) {
        this.executables = executables;
        this.killGrace = properties.killGrace();
        this.perl = required("perl");
        this.kill = required("kill");
    }

    /** Refuses to start the dashboard without it (run.sh checks first; this holds however it is started). */
    private String required(String tool) {
        return executables.find(tool).orElseThrow(() -> new IllegalStateException(tool + " is not on the PATH as a "
                + "program: the dashboard runs every command in a process group of its own, so that a stop reaches "
                + "what it left behind, and refuses to run any without it (showcase/dashboard/README.md)")).toString();
    }

    /** Runs a command, handing each output line (stdout and stderr merged) to {@code lines} as it arrives. */
    public Outcome stream(Command command, Consumer<String> lines, Control control) {
        var started = System.nanoTime();
        Process process;
        try {
            process = start(command, true);
        } catch (IOException e) {
            lines.accept("could not start " + command.displayLine() + ": " + e.getMessage());
            return new Outcome(127, false, close(control), since(started));
        }
        synchronized (control) {
            control.started = process;
            startStopping(control);         // cancelled before it started: stop it now
        }
        var reader = Thread.ofVirtual().start(() -> readLines(process.getInputStream(), lines));
        var timedOut = !waitFor(process, command.timeout());
        if (timedOut) {
            lines.accept("timed out after " + human(command.timeout()) + ": stopping it and everything it started");
            report(killTree(process), lines);
        }
        finishReader(reader, process.getInputStream());
        var cancelled = close(control);
        if (cancelled) {
            awaitStop(control);     // the command exits on SIGTERM; what it started may still be in its grace period
            report(control.problem, lines);
        }
        var exit = process.isAlive() ? null : process.exitValue();
        var stopped = timedOut || cancelled;
        return new Outcome(stopped ? null : exit, timedOut, cancelled, since(started));
    }

    /**
     * Stops a running command's whole tree (Cancel) without blocking the caller; {@link #stream} returns only once
     * that stop has finished, so a cancelled start is cleaned up after everything it started is gone. False, and
     * nothing is stopped, when the command is already over ({@code stream} has decided its outcome).
     */
    public boolean cancel(Control control) {
        synchronized (control) {
            if (control.closed) {
                return false;
            }
            control.cancelled = true;
            startStopping(control);
            return true;
        }
    }

    /** Stops a running command's whole tree and waits for it (the dashboard shutting down). */
    public void stopNow(Control control) {
        if (cancel(control)) {
            awaitStop(control);
        }
    }

    /** The command is over: whether it was cancelled is settled here, and no later cancel changes or stops anything. */
    private static boolean close(Control control) {
        synchronized (control) {
            control.closed = true;
            return control.cancelled;
        }
    }

    private static void report(String problem, Consumer<String> lines) {
        if (problem != null) {
            lines.accept(problem);
        }
    }

    /** Under the control's lock: starts the one stop of the tree once the control is cancelled and started. */
    private void startStopping(Control control) {
        if (control.cancelled && control.started != null && control.stopping == null) {
            var process = control.started;
            control.stopping = Thread.ofVirtual().start(() -> control.problem = killTree(process));
        }
    }

    private void awaitStop(Control control) {
        Thread stopping;
        synchronized (control) {
            stopping = control.stopping;
        }
        if (stopping == null) {
            return;                 // cancelled before anything was started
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
        Process process;
        try {
            process = start(command, false);
        } catch (IOException e) {
            return new Captured(127, "", e.getMessage(), false, since(started), false);
        }
        var out = new StringBuilder();
        var err = new StringBuilder();
        var outCut = new boolean[1];
        var outReader = Thread.ofVirtual().start(() -> outCut[0] = drain(process.getInputStream(), out, MAX_CAPTURE));
        var errReader = Thread.ofVirtual().start(() -> drain(process.getErrorStream(), err, 64 * 1024));
        var timedOut = !waitFor(process, command.timeout());
        if (timedOut) {
            killTree(process);
        }
        finishReader(outReader, process.getInputStream());
        finishReader(errReader, process.getErrorStream());
        Integer exit = process.isAlive() || timedOut ? null : process.exitValue();
        return new Captured(exit, out.toString(), err.toString().strip(), timedOut, since(started), outCut[0]);
    }

    private Process start(Command command, boolean mergeErrors) throws IOException {
        // A process group of its own, then exec the command itself: the argv is passed as a list, never parsed.
        var argv = new ArrayList<>(List.of(perl, "-e", "setpgrp(0, 0) or die \"no process group: $!\\n\"; "
                + "exec { $ARGV[0] } @ARGV or die \"exec: $!\\n\"", "--"));
        argv.addAll(command.argv());
        var builder = new ProcessBuilder(argv).directory(command.cwd().toFile()).redirectErrorStream(mergeErrors);
        builder.environment().put("PATH", executables.pathValue());
        builder.redirectInput(ProcessBuilder.Redirect.from(new java.io.File("/dev/null")));
        return builder.start();
    }

    /**
     * SIGTERM to the command's process group, the process and every descendant; SIGKILL to whatever is still alive
     * after the grace period. Descendants are looked up again before the SIGKILL (one may have started since). Null
     * when everything is confirmed gone; otherwise what couldn't be confirmed, also logged.
     */
    String killTree(Process process) {
        var tree = new ArrayList<ProcessHandle>(process.descendants().toList());
        tree.add(process.toHandle());
        signalGroup(process, "TERM");
        tree.forEach(ProcessHandle::destroy);
        if (gone(process, tree, killGrace)) {
            return null;
        }
        var left = new ArrayList<ProcessHandle>(process.descendants().toList());
        left.addAll(tree);
        var killed = signalGroup(process, "KILL");
        left.stream().filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly);
        if (gone(process, left, Duration.ofSeconds(5))) {
            return null;
        }
        var problem = "could not confirm that everything this command started is stopped (process group "
                + process.pid() + (killed.error() == null ? "" : ": " + killed.error()) + ")";
        log.error(problem);
        return problem;
    }

    /** Waits until every known process of the tree is dead and the group has no member; false if that takes longer. */
    private boolean gone(Process process, List<ProcessHandle> tree, Duration within) {
        var until = System.nanoTime() + within.toNanos();
        while (tree.stream().anyMatch(ProcessHandle::isAlive) || !signalGroup(process, "0").gone()) {
            if (System.nanoTime() >= until) {
                return false;
            }
            sleep(50);
        }
        return true;
    }

    /**
     * {@code kill -<signal> -- -<pgid>}: the group outlives its leader, so it is signalled by number. Only kill's own
     * "No such process" means the group is gone; any other failure is an answer we don't have.
     */
    private Signalled signalGroup(Process leader, String signal) {
        try {
            var builder = new ProcessBuilder(kill, "-" + signal, "--", "-" + leader.pid()).redirectErrorStream(true);
            builder.environment().put("LC_ALL", "C");
            var p = builder.start();
            var said = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            if (p.waitFor() == 0) {
                return new Signalled(false, null);
            }
            return said.contains("No such process") ? new Signalled(true, null) : new Signalled(false, said);
        } catch (IOException e) {
            return new Signalled(false, e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Signalled(false, "interrupted");
        }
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
