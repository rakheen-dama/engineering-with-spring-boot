package com.engineeringwithspringboot.showcase.dashboard.actions;

import com.engineeringwithspringboot.showcase.dashboard.ApiException;
import com.engineeringwithspringboot.showcase.dashboard.DashboardProperties;
import com.engineeringwithspringboot.showcase.dashboard.catalog.ShowcaseRoot;
import com.engineeringwithspringboot.showcase.dashboard.exec.Command;
import com.engineeringwithspringboot.showcase.dashboard.exec.CommandLog;
import com.engineeringwithspringboot.showcase.dashboard.exec.Env;
import com.engineeringwithspringboot.showcase.dashboard.exec.ProcessRunner;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
 * lines of the app's logs go into its output, then the app's {@code down} runs, so nothing is left half-running.
 */
@Component
public class Actions {

    private static final Logger log = LoggerFactory.getLogger(Actions.class);

    /** What to run: the command and, for a start, the cleanup that follows a failure. */
    public record Plan(String app, Env env, String verb, Command main, Command cleanupLogs, Command cleanupDown) {

        public static Plan of(String app, Env env, String verb, Command main) {
            return new Plan(app, env, verb, main, null, null);
        }
    }

    private final ProcessRunner runner;
    private final CommandLog commandLog;
    private final ShowcaseRoot root;
    private final DashboardProperties properties;
    private final Deque<Action> history = new ArrayDeque<>();
    private final AtomicLong ids = new AtomicLong();
    private Action running;
    private volatile boolean shuttingDown;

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
        Thread.ofVirtual().name("action-" + action.id).start(() -> execute(action, plan));
        return action;
    }

    private void execute(Action action, Plan plan) {
        var runs = new ArrayList<CommandLog.Run>();
        var state = Action.State.FAILED;        // unless the run says otherwise (an Error escaping leaves it failed)
        Integer exitCode = null;
        Action.Cleanup cleanup = null;
        try {
            var main = plan.main();
            var outcome = runner.stream(main, action.output::append, action.control);
            runs.add(run(main, outcome));
            state = outcome.cancelled() ? Action.State.CANCELLED
                    : outcome.timedOut() ? Action.State.TIMED_OUT
                    : outcome.succeeded() ? Action.State.SUCCEEDED : Action.State.FAILED;
            exitCode = outcome.exitCode();
            if (!outcome.succeeded() && plan.cleanupDown() != null && !shuttingDown) {
                cleanup = cleanup(action, plan, state, runs);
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
            runs.add(run(plan.cleanupLogs(), runner.stream(plan.cleanupLogs(), out::append, new ProcessRunner.Control())));
        }
        out.append("$ " + plan.cleanupDown().displayLine());
        commands.add(plan.cleanupDown().displayLine());
        var down = runner.stream(plan.cleanupDown(), out::append, new ProcessRunner.Control());
        runs.add(run(plan.cleanupDown(), down));
        out.append("── cleanup finished: " + (down.succeeded() ? "stopped" : "the stop failed (exit " + down.exitCode() + ")")
                + " ──");
        return new Action.Cleanup(commands, down.exitCode());
    }

    private static CommandLog.Run run(Command command, ProcessRunner.Outcome outcome) {
        return new CommandLog.Run(command.displayLine(), outcome.exitCode(), outcome.duration().toMillis(),
                outcome.timedOut());
    }

    /**
     * The dashboard is stopping: the running action's command and everything it started are stopped before the JVM
     * exits (synchronously: a JVM exit waits for no virtual thread). Its cleanup is not run: stopping the dashboard
     * mid-start leaves the app's own {@code down} to the user, said in the log.
     */
    @PreDestroy
    public void shutdown() {
        shuttingDown = true;
        Action action;
        synchronized (this) {
            action = running;
        }
        if (action != null) {
            log.warn("the dashboard is stopping during action {} ({}): stopping {} and everything it started; "
                    + "run the app's down to clean up", action.id, action.describe(), action.command);
            action.output.append("── the dashboard is stopping: this action is stopped ──");
            runner.stopNow(action.control);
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
        action.output.append("── cancel requested: stopping " + action.command + " and everything it started ──");
        runner.cancel(action.control);
    }
}
