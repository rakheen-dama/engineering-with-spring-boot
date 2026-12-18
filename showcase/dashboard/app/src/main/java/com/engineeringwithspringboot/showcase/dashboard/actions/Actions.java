package com.engineeringwithspringboot.showcase.dashboard.actions;

import com.engineeringwithspringboot.showcase.dashboard.ApiException;
import com.engineeringwithspringboot.showcase.dashboard.DashboardProperties;
import com.engineeringwithspringboot.showcase.dashboard.catalog.ShowcaseRoot;
import com.engineeringwithspringboot.showcase.dashboard.exec.Command;
import com.engineeringwithspringboot.showcase.dashboard.exec.CommandLog;
import com.engineeringwithspringboot.showcase.dashboard.exec.Commands;
import com.engineeringwithspringboot.showcase.dashboard.exec.Env;
import com.engineeringwithspringboot.showcase.dashboard.exec.ProcessRunner;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Runs actions, one at a time. A request that arrives while one runs is refused (409, naming it) before anything is
 * checked or executed. A start that fails, times out or is cancelled is cleaned up in the same action: the last 200
 * lines of the app's logs go into its output, then the app's {@code down} runs, so nothing is left half-running. The
 * one exception: the app was already running there and the start ended before its script's deploy marker
 * ({@link Commands#deployMarker}), so it changed nothing, and the running app is left alone.
 */
@Component
public class Actions {

    private static final Logger log = LoggerFactory.getLogger(Actions.class);

    /**
     * What to run: the command and, for a start, the cleanup that follows a failure. {@code alreadyRunning}: the app was
     * running in this environment when the start was accepted.
     */
    public record Plan(String app, Env env, String verb, Command main, Command cleanupLogs, Command cleanupDown,
                       boolean alreadyRunning) {

        public static Plan of(String app, Env env, String verb, Command main) {
            return new Plan(app, env, verb, main, null, null, false);
        }
    }

    private final ProcessRunner runner;
    private final CommandLog commandLog;
    private final ShowcaseRoot root;
    private final DashboardProperties properties;
    private final Deque<Action> history = new ArrayDeque<>();
    private final AtomicLong ids = new AtomicLong();
    private Action running;
    // guarded by this: the action's thread, the control of the phase it is in (main, cleanup logs, cleanup down) and
    // whether the dashboard is stopping (no phase starts after that)
    private Thread worker;
    private ProcessRunner.Control active;
    private boolean shuttingDown;

    public Actions(ProcessRunner runner, CommandLog commandLog, ShowcaseRoot root, DashboardProperties properties) {
        this.runner = runner;
        this.commandLog = commandLog;
        this.root = root;
        this.properties = properties;
    }

    /**
     * Starts an action. {@code prepare} runs under the lock, after the busy check: it validates and builds the plan, and
     * whatever it throws is answered without anything having run.
     */
    public synchronized Action start(Supplier<Plan> prepare) {
        if (running != null) {
            throw new ApiException(HttpStatus.CONFLICT, "an action is running: " + running.describe(),
                    Map.of("runningAction", running.view(false)));
        }
        var plan = prepare.get();
        var main = plan.main();
        var action = new Action(String.valueOf(ids.incrementAndGet()), plan.app(), plan.env(), plan.verb(),
                main.displayLine(), root.repo().relativize(main.cwd()).toString(), properties.outputCap());
        running = action;
        history.addFirst(action);
        while (history.size() > properties.history()) {
            history.removeLast();
        }
        log.info("action {} started: {} ({})", action.id, main.displayLine(), action.describe());
        worker = Thread.ofVirtual().name("action-" + action.id).start(() -> execute(action, plan));
        return action;
    }

    private void execute(Action action, Plan plan) {
        var runs = new ArrayList<CommandLog.Run>();
        var state = Action.State.FAILED;        // unless the run says otherwise (an Error escaping leaves it failed)
        Integer exitCode = null;
        Action.Cleanup cleanup = null;
        try {
            var main = plan.main();
            var deploying = new AtomicBoolean();
            var marker = plan.alreadyRunning() ? Commands.deployMarker(plan.app(), plan.env()) : null;
            var outcome = phase(main, line -> {
                if (line.equals(marker)) {
                    deploying.set(true);
                }
                action.output.append(line);
            }, action.control);
            if (outcome == null) {
                return;     // the dashboard was stopping before it began (state stays failed)
            }
            runs.add(run(main, outcome));
            state = outcome.cancelled() ? Action.State.CANCELLED
                    : outcome.timedOut() ? Action.State.TIMED_OUT
                    : outcome.succeeded() ? Action.State.SUCCEEDED : Action.State.FAILED;
            exitCode = outcome.exitCode();
            if (!outcome.succeeded() && plan.cleanupDown() != null && !stopping()) {
                if (plan.alreadyRunning() && !deploying.get()) {
                    action.output.append("── no cleanup: " + plan.app() + " (" + plan.env().key() + ") was already running, "
                            + "and this start ended before it changed it ──");
                } else {
                    cleanup = cleanup(action, plan, state, runs);
                }
            }
        } catch (RuntimeException e) {
            log.error("action {} failed to run", action.id, e);
            action.output.append("the dashboard could not run this action: " + e.getMessage());
            state = Action.State.FAILED;
        } finally {
            // published last and in one write: the action is over only when its cleanup is
            action.end(new Action.End(state, exitCode, cleanup, java.time.Instant.now()));
            commandLog.record("action", action.id, runs);
            log.info("action {} ended: {} (exit {}{})", action.id, state.key(), exitCode,
                    cleanup == null ? "" : ", cleaned up: exit " + cleanup.exitCode());
            synchronized (this) {
                running = null;
            }
            action.output.end();
        }
    }

    private Action.Cleanup cleanup(Action action, Plan plan, Action.State state, List<CommandLog.Run> runs) {
        var out = action.output;
        out.append("── cleanup: the start did not finish (" + state.key() + "). The last 200 log lines, then "
                + "everything it started is stopped ──");
        var commands = new ArrayList<String>();
        if (plan.cleanupLogs() != null) {
            out.append("$ " + plan.cleanupLogs().displayLine());
            commands.add(plan.cleanupLogs().displayLine());
            var logs = phase(plan.cleanupLogs(), out::append, new ProcessRunner.Control());
            if (logs != null) {
                runs.add(run(plan.cleanupLogs(), logs));
            }
        }
        out.append("$ " + plan.cleanupDown().displayLine());
        commands.add(plan.cleanupDown().displayLine());
        var down = phase(plan.cleanupDown(), out::append, new ProcessRunner.Control());
        if (down == null) {
            out.append("── cleanup not finished: the dashboard is stopping; run the app's down ──");
            return new Action.Cleanup(commands, null);
        }
        runs.add(run(plan.cleanupDown(), down));
        out.append("── cleanup finished: " + (down.succeeded() ? "stopped" : "the stop failed (exit " + down.exitCode() + ")")
                + " ──");
        return new Action.Cleanup(commands, down.exitCode());
    }

    /**
     * Runs one phase of the action with its own control (so a Cancel of the main command doesn't cancel the cleanup),
     * registered as the active one for a shutdown to stop. Null when the dashboard is stopping: no phase starts then.
     */
    private ProcessRunner.Outcome phase(Command command, java.util.function.Consumer<String> out,
                                        ProcessRunner.Control control) {
        synchronized (this) {
            if (shuttingDown) {
                return null;
            }
            active = control;
        }
        try {
            return runner.stream(command, out, control);
        } finally {
            synchronized (this) {
                active = null;
            }
        }
    }

    private synchronized boolean stopping() {
        return shuttingDown;
    }

    private static CommandLog.Run run(Command command, ProcessRunner.Outcome outcome) {
        return new CommandLog.Run(command.displayLine(), outcome.exitCode(), outcome.duration().toMillis(),
                outcome.timedOut());
    }

    /**
     * The dashboard is stopping: whatever phase the running action is in (its command, or a failed start's cleanup) is
     * stopped with everything it started, no further phase begins, and the action's thread is waited for, all before
     * the JVM exits (a JVM exit waits for no virtual thread). A start's cleanup that this cuts short is left to the
     * user (the app's own {@code down}), said in the log and in the action's output.
     */
    @PreDestroy
    public void shutdown() {
        Action action;
        ProcessRunner.Control phase;
        Thread thread;
        synchronized (this) {
            shuttingDown = true;
            action = running;
            phase = active;
            thread = worker;
        }
        if (action == null) {
            return;
        }
        log.warn("the dashboard is stopping during action {} ({}): stopping {} and everything it started; "
                + "run the app's down to clean up", action.id, action.describe(), action.command);
        action.output.append("── the dashboard is stopping: this action is stopped ──");
        if (phase != null) {
            runner.stopNow(phase);
        }
        try {
            thread.join(properties.killGrace().plusSeconds(20));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public synchronized Optional<Action> running() {
        return Optional.ofNullable(running);
    }

    public synchronized List<Action> recent() {
        return List.copyOf(history);
    }

    public synchronized Optional<Action> find(String id) {
        return history.stream().filter(a -> a.id.equals(id)).findFirst();
    }

    /** Stops the action's command and everything it started; a cancelled start is then cleaned up. */
    public void cancel(Action action) {
        var state = action.state();
        if (state != Action.State.RUNNING) {
            throw new ApiException(HttpStatus.CONFLICT, "action " + action.id + " has already ended (" + state.key() + ")");
        }
        if (!runner.cancel(action.control)) {
            throw new ApiException(HttpStatus.CONFLICT, "action " + action.id + " can't be cancelled any more: its "
                    + "command is over and what follows it (the cleanup) runs to its end");
        }
        action.output.append("── cancel requested: stopping " + action.command + " and everything it started ──");
    }
}
