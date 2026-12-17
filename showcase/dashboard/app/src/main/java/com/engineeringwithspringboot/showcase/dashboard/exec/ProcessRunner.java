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
import org.springframework.stereotype.Component;

/**
 * Runs a {@link Command} with ProcessBuilder (no shell) and the dashboard's PATH. Output is read line by line (each
 * line capped at 8 KB, colour codes removed); a command that outlives its timeout, or is cancelled, has its whole
 * process tree stopped: SIGTERM to every descendant and the process, then SIGKILL to whatever is left after
 * {@code dashboard.kill-grace}.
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

    /** A probe's result: its exit code and what it printed. */
    public record Captured(Integer exitCode, String out, String err, boolean timedOut, Duration duration) {

        public boolean ok() {
            return exitCode != null && exitCode == 0 && !timedOut;
        }
    }

    /** Lets a caller stop a running command (an action's Cancel). */
    public static final class Control {
        private volatile Process process;
        private volatile boolean cancelled;

        public boolean cancelled() {
            return cancelled;
        }
    }

    private final Executables executables;
    private final Duration killGrace;

    public ProcessRunner(Executables executables, DashboardProperties properties) {
        this.executables = executables;
        this.killGrace = properties.killGrace();
    }

    /** Runs a command, handing each output line (stdout and stderr merged) to {@code lines} as it arrives. */
    public Outcome stream(Command command, Consumer<String> lines, Control control) {
        var started = System.nanoTime();
        Process process;
        try {
            process = builder(command).redirectErrorStream(true).start();
        } catch (IOException e) {
            lines.accept("could not start " + command.displayLine() + ": " + e.getMessage());
            return new Outcome(127, false, false, since(started));
        }
        control.process = process;
        if (control.cancelled) {
            killTree(process);
        }
        var reader = Thread.ofVirtual().start(() -> readLines(process.getInputStream(), lines));
        var timedOut = !waitFor(process, command.timeout());
        if (timedOut) {
            lines.accept("timed out after " + human(command.timeout()) + ": stopping it and everything it started");
            killTree(process);
        }
        finishReader(reader, process.getInputStream());
        var exit = process.isAlive() ? null : process.exitValue();
        var stopped = timedOut || control.cancelled;
        return new Outcome(stopped ? null : exit, timedOut, control.cancelled, since(started));
    }

    /** Stops a running command's whole tree (Cancel). */
    public void cancel(Control control) {
        control.cancelled = true;
        var process = control.process;
        if (process != null) {
            Thread.ofVirtual().start(() -> killTree(process));
        }
    }

    /** Runs a short read-only command and returns what it printed. */
    public Captured capture(Command command) {
        var started = System.nanoTime();
        Process process;
        try {
            process = builder(command).start();
        } catch (IOException e) {
            return new Captured(127, "", e.getMessage(), false, since(started));
        }
        var out = new StringBuilder();
        var err = new StringBuilder();
        var outReader = Thread.ofVirtual().start(() -> drain(process.getInputStream(), out, MAX_CAPTURE));
        var errReader = Thread.ofVirtual().start(() -> drain(process.getErrorStream(), err, 64 * 1024));
        var timedOut = !waitFor(process, command.timeout());
        if (timedOut) {
            killTree(process);
        }
        finishReader(outReader, process.getInputStream());
        finishReader(errReader, process.getErrorStream());
        Integer exit = process.isAlive() || timedOut ? null : process.exitValue();
        return new Captured(exit, out.toString(), err.toString().strip(), timedOut, since(started));
    }

    private ProcessBuilder builder(Command command) {
        var builder = new ProcessBuilder(command.argv()).directory(command.cwd().toFile());
        builder.environment().put("PATH", executables.pathValue());
        builder.redirectInput(ProcessBuilder.Redirect.from(new java.io.File("/dev/null")));
        return builder;
    }

    /** SIGTERM to the process and every descendant; SIGKILL to whatever is still alive after the grace period. */
    void killTree(Process process) {
        var tree = new ArrayList<ProcessHandle>(process.descendants().toList());
        tree.add(process.toHandle());
        tree.forEach(ProcessHandle::destroy);
        var deadline = System.nanoTime() + killGrace.toNanos();
        while (System.nanoTime() < deadline && tree.stream().anyMatch(ProcessHandle::isAlive)) {
            sleep(100);
        }
        var left = new ArrayList<ProcessHandle>(process.descendants().toList());
        left.addAll(tree);
        left.stream().filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly);
        waitFor(process, Duration.ofSeconds(5));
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

    private static void drain(InputStream stream, StringBuilder sink, int cap) {
        try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            var buffer = new char[8192];
            int n;
            while ((n = reader.read(buffer)) != -1) {
                if (sink.length() < cap) {
                    sink.append(buffer, 0, Math.min(n, cap - sink.length()));
                }
            }
        } catch (IOException e) {
            // closed while reading: keep what arrived
        }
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
