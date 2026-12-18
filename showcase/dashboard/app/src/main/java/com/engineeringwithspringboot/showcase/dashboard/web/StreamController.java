package com.engineeringwithspringboot.showcase.dashboard.web;

import com.engineeringwithspringboot.showcase.dashboard.ApiException;
import com.engineeringwithspringboot.showcase.dashboard.actions.Action;
import com.engineeringwithspringboot.showcase.dashboard.actions.Actions;
import com.engineeringwithspringboot.showcase.dashboard.actions.Output;
import com.engineeringwithspringboot.showcase.dashboard.catalog.Catalog;
import com.engineeringwithspringboot.showcase.dashboard.exec.CommandLog;
import com.engineeringwithspringboot.showcase.dashboard.exec.Commands;
import com.engineeringwithspringboot.showcase.dashboard.exec.Env;
import com.engineeringwithspringboot.showcase.dashboard.exec.ProcessRunner;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Server-sent events: an action's output ({@code line} events, then one {@code end}) and a running app's log tail. A
 * viewer that goes away is noticed when a write fails: a quiet stream gets a comment every 5 s (the first write after
 * the browser closes can still succeed into the socket's buffer, so it takes up to two), and its log process is killed.
 * At most two log tails run at once.
 *
 * <p>Each viewer has a bounded queue ({@value #QUEUE_CAP} lines). A viewer that falls that far behind is disconnected
 * (its stream completes without an {@code end} event; the page then shows the action as the dashboard has it, output
 * included) rather than holding memory or slowing the action: lines are offered, never waited for. The side that
 * produces the lines does the disconnecting (it unsubscribes the viewer, or stops the tail's process), because the
 * sender may be stuck in a write to a browser that stopped reading.
 */
@RestController
@RequestMapping("/api")
class StreamController {

    private static final Duration HEARTBEAT = Duration.ofSeconds(5);
    private static final Object END = new Object();
    static final int QUEUE_CAP = 5_000;

    private final Actions actions;
    private final Commands commands;
    private final Catalog catalog;
    private final ProcessRunner runner;
    private final CommandLog commandLog;
    private final Semaphore tails = new Semaphore(2);

    StreamController(Actions actions, Commands commands, Catalog catalog, ProcessRunner runner, CommandLog commandLog) {
        this.actions = actions;
        this.commands = commands;
        this.catalog = catalog;
        this.runner = runner;
        this.commandLog = commandLog;
    }

    record LineEvent(long n, String text) {
    }

    record EndEvent(String state, Integer exitCode, Long durationMs) {
    }

    @GetMapping(value = "/actions/{id}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter action(@PathVariable String id) {
        var action = actions.find(id).orElseThrow(() -> ApiException.notFound("no action " + id));
        var emitter = new SseEmitter(0L);
        follow(id, action.output(), () -> action.view(false), emitter);
        return emitter;
    }

    static void follow(String id, Output output, Supplier<Action.View> view, SseEmitter emitter) {
        var queue = new LinkedBlockingQueue<Object>(QUEUE_CAP);
        var overflow = new AtomicBoolean();
        var listener = new Output.Listener() {
            @Override
            public void line(Output.Line line) {
                if (!queue.offer(line)) {
                    overflow.set(true);
                    output.unfollow(this);      // here, not by the sender: it may be stuck in a write
                }
            }

            @Override
            public void end() {
                if (!queue.offer(END)) {
                    overflow.set(true);
                }
            }
        };
        var snapshot = output.follow(listener);
        Thread.ofVirtual().name("sse-action-" + id).start(() -> {
            try {
                long last = -1;
                for (var line : snapshot.lines()) {
                    send(emitter, "line", new LineEvent(line.n(), line.text()));
                    last = Math.max(last, line.n());
                }
                if (!snapshot.ended()) {
                    while (true) {
                        if (overflow.get()) {
                            emitter.complete();         // too slow: disconnected; the page re-reads the action
                            return;
                        }
                        var next = poll(queue);
                        if (next == END) {
                            break;
                        }
                        if (next instanceof Output.Line line) {
                            if (line.n() > last) {
                                send(emitter, "line", new LineEvent(line.n(), line.text()));
                                last = line.n();
                            }
                        } else {
                            emitter.send(SseEmitter.event().comment("keep-alive"));
                        }
                    }
                }
                var end = view.get();
                send(emitter, "end", new EndEvent(end.state().key(), end.exitCode(), end.durationMs()));
                emitter.complete();
            } catch (IOException | IllegalStateException e) {
                emitter.completeWithError(e);
            } finally {
                output.unfollow(listener);
            }
        });
    }

    /** Follows the app's logs: {@code docker compose logs -f} locally, {@code kubectl logs -f} on k3d. */
    @GetMapping(value = "/apps/{id}/logs/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter logs(@PathVariable String id, @RequestParam String env, @RequestParam(required = false) String service) {
        var app = catalog.app(id).orElseThrow(() -> ApiException.notFound("no app in the catalogue with this id"));
        var where = Env.parse(env).orElseThrow(() -> ApiException.unprocessable("env must be local or k3d"));
        var command = commands.followLogs(app.id(), where, service);
        if (!tails.tryAcquire()) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "two log tails are open already: close one first",
                    Map.of());
        }
        var emitter = new SseEmitter(0L);
        var control = new ProcessRunner.Control();
        var queue = new LinkedBlockingQueue<Object>(QUEUE_CAP);
        var overflow = new AtomicBoolean();
        Runnable stop = () -> runner.cancel(control);
        emitter.onCompletion(stop);
        emitter.onTimeout(stop);
        emitter.onError(e -> stop.run());
        // The permit stands for the tail process, so this thread, which owns the process, gives it back when the
        // process ends: a sender stuck on a write to a reader that stopped reading can't hold it. On overflow the
        // process is stopped here, whatever the sender is doing.
        Thread.ofVirtual().name("log-tail-" + id).start(() -> {
            try {
                var outcome = runner.stream(command, text -> {
                    if (!queue.offer(text) && overflow.compareAndSet(false, true)) {
                        stop.run();                 // the viewer can't keep up: stop following
                    }
                }, control);
                commandLog.record("log tail", null, List.of(new CommandLog.Run(command.displayLine(),
                        outcome.exitCode(), outcome.duration().toMillis(), outcome.timedOut())));
            } finally {
                tails.release();
                if (!queue.offer(END)) {
                    overflow.set(true);
                }
            }
        });
        Thread.ofVirtual().name("sse-logs-" + id).start(() -> {
            long n = 0;
            try {
                while (true) {
                    if (overflow.get()) {
                        stop.run();
                        emitter.complete();
                        return;
                    }
                    var next = poll(queue);
                    if (next == END) {
                        break;
                    }
                    if (next instanceof String text) {
                        send(emitter, "line", new LineEvent(++n, text));
                    } else {
                        emitter.send(SseEmitter.event().comment("keep-alive"));
                    }
                }
                send(emitter, "end", new EndEvent("ended", null, null));
                emitter.complete();
            } catch (IOException | IllegalStateException e) {
                stop.run();
                emitter.completeWithError(e);
            }
        });
        return emitter;
    }

    /** The next item, or null after the heartbeat interval (the caller then sends a keep-alive comment). */
    private static Object poll(BlockingQueue<Object> queue) {
        try {
            return queue.poll(HEARTBEAT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return END;
        }
    }

    private static void send(SseEmitter emitter, String name, Object data) throws IOException {
        emitter.send(SseEmitter.event().name(name).data(data, MediaType.APPLICATION_JSON));
    }
}
