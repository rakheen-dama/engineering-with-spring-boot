package com.engineeringwithspringboot.showcase.dashboard.actions;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * An action's output: numbered lines, at most {@code cap} bytes of them (the oldest are dropped first, and the first
 * line kept says how many went), and the viewers following it live.
 */
public final class Output {

    public record Line(long n, String text) {
    }

    /** What a viewer receives. {@code end} is called once, after the last line. */
    public interface Listener {
        void line(Line line);

        void end();
    }

    /** The lines so far, plus how many were dropped before them. */
    public record Snapshot(long dropped, List<Line> lines, boolean ended) {
    }

    private final int cap;
    private final ArrayDeque<Line> lines = new ArrayDeque<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private long bytes;
    private long next = 1;
    private long dropped;
    private boolean ended;

    public Output(int cap) {
        this.cap = cap;
    }

    public void append(String text) {
        Line line;
        synchronized (this) {
            if (ended) {
                return;
            }
            line = new Line(next++, text);
            lines.addLast(line);
            bytes += size(text);
            while (bytes > cap && lines.size() > 1) {
                bytes -= size(lines.removeFirst().text());
                dropped++;
            }
        }
        listeners.forEach(l -> l.line(line));
    }

    public void end() {
        synchronized (this) {
            if (ended) {
                return;
            }
            ended = true;
        }
        listeners.forEach(Listener::end);
        listeners.clear();
    }

    /** The lines so far and, atomically with them, registration for what follows (unless it has ended). */
    public synchronized Snapshot follow(Listener listener) {
        if (!ended) {
            listeners.add(listener);
        }
        return snapshot();
    }

    public void unfollow(Listener listener) {
        listeners.remove(listener);
    }

    public synchronized Snapshot snapshot() {
        var copy = new ArrayList<Line>(lines.size() + 1);
        if (dropped > 0) {
            copy.add(new Line(0, "… " + dropped + " earlier lines dropped (output is capped at " + (cap / 1024) + " KB)"));
        }
        copy.addAll(lines);
        return new Snapshot(dropped, copy, ended);
    }

    private static int size(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length + 1;
    }
}
