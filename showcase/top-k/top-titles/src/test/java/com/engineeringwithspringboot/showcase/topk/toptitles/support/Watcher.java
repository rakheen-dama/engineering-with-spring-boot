package com.engineeringwithspringboot.showcase.topk.toptitles.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Asks for a revision again and again, one question after the other, and notes every time that it went down. */
public final class Watcher {

    private final List<String> wentBack = new CopyOnWriteArrayList<>();
    private final FutureTask<Long> asking;
    private volatile boolean stopped;

    /** @param question 0: nothing there */
    private Watcher(LongSupplier question) {
        asking = new FutureTask<>(() -> {
            long highest = 0, answers = 0;
            while (!stopped) {
                long now = question.getAsLong();
                if (now > 0) {
                    answers++;
                    if (now < highest) {
                        wentBack.add(now + " after " + highest);
                    }
                    highest = Math.max(highest, now);
                }
            }
            return answers;
        });
        Thread.ofVirtual().start(asking);
    }

    /** Of the instances' APIs in turn, as a page behind a load balancer sees them. */
    public static Watcher of(String window, Api... instances) {
        var turn = new int[1];
        return new Watcher(() -> {
            var board = instances[turn[0]++ % instances.length].board(window);
            return board.status() == 200 ? board.revision() : 0;
        });
    }

    /** What there is in Redis itself, thousands of times a second. */
    public static Watcher of(Redis redis, String key) {
        var commands = redis.commands();
        return new Watcher(() -> {
            var revision = commands.hget("top:" + key, "revision");
            return revision == null ? 0 : Long.parseLong(revision);
        });
    }

    /** Ends the watching. */
    public void neverWentBack() throws Exception {
        stopped = true;
        assertThat(asking.get(30, TimeUnit.SECONDS)).as("answers").isGreaterThan(20);
        assertThat(wentBack).as("a revision after a higher one").isEmpty();
    }
}
