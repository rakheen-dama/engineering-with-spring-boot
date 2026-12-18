package com.engineeringwithspringboot.showcase.dashboard.state;

import com.engineeringwithspringboot.showcase.dashboard.DashboardProperties;
import com.engineeringwithspringboot.showcase.dashboard.actions.Action;
import com.engineeringwithspringboot.showcase.dashboard.actions.Actions;
import com.engineeringwithspringboot.showcase.dashboard.catalog.Catalog;
import com.engineeringwithspringboot.showcase.dashboard.exec.Command;
import com.engineeringwithspringboot.showcase.dashboard.exec.CommandLog;
import com.engineeringwithspringboot.showcase.dashboard.exec.Commands;
import com.engineeringwithspringboot.showcase.dashboard.exec.Env;
import com.engineeringwithspringboot.showcase.dashboard.exec.Executables;
import com.engineeringwithspringboot.showcase.dashboard.exec.ProcessRunner;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import com.engineeringwithspringboot.showcase.dashboard.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * What is running, read from the tools every time (cached for {@code dashboard.state-cache}, so several tabs don't
 * multiply the probes). An app runs locally when its compose project {@code showcase-<id>} has a running container,
 * and on k3d when a Helm release exists in namespace {@code showcase-<id>}: the same rule the apps' scripts use. More
 * than one entry is a violation of the one-app rule (started outside the dashboard), shown as such.
 */
@Service
public class StateService {

    public record Part(String name, String service, String state, String health, Integer restarts, Long memBytes,
                       Long limitBytes) {
    }

    public record Links(String ui, String jaeger, String apiDocs) {
    }

    public record RunningApp(String id, String title, Env env, HealthProbe.Health health, Instant since,
                             List<Part> parts, Long memBytes, Links links) {
    }

    /** Where something runs, without the details: what start and platform checks need. */
    public record Where(String id, Env env) {

        public String describe() {
            return id + " (" + env.key() + ")";
        }
    }

    public record Platform(boolean cluster, boolean clusterRunning, Map<String, Boolean> operators, Long nodeMemBytes,
                           Long nodeLimitBytes) {
    }

    public record State(Instant at, boolean docker, String dockerError, Platform k3d, List<RunningApp> running,
                        boolean violation, Action.View action) {
    }

    private static final Map<String, String> OPERATORS = Map.of(
            "envoy-gateway-system", "eg", "cnpg-system", "cnpg", "strimzi-system", "strimzi");
    private static final String K3D_NODE = "k3d-showcase-server-0";

    private final Commands commands;
    private final ProcessRunner runner;
    private final HealthProbe health;
    private final Catalog catalog;
    private final Actions actions;
    private final CommandLog commandLog;
    private final Executables executables;
    private final DashboardProperties properties;

    private State cached;
    private long cachedAt;
    private volatile Map<String, Probes.Memory> stats = Map.of();
    private volatile long statsAt;
    private final AtomicBoolean statsRunning = new AtomicBoolean();
    private volatile Set<String> images = Set.of();
    private volatile long imagesAt;

    public StateService(Commands commands, ProcessRunner runner, HealthProbe health, Catalog catalog, Actions actions,
                        CommandLog commandLog, Executables executables, DashboardProperties properties) {
        this.commands = commands;
        this.runner = runner;
        this.health = health;
        this.catalog = catalog;
        this.actions = actions;
        this.commandLog = commandLog;
        this.executables = executables;
        this.properties = properties;
    }

    /** The state, from the cache if it is fresh. */
    public synchronized State state() {
        var now = System.nanoTime();
        if (cached == null || now - cachedAt > properties.stateCache().toNanos()) {
            cached = read();
            cachedAt = System.nanoTime();
        }
        return withAction(cached);
    }

    /** Re-read now (after an action, or before deciding whether a start must replace something). */
    public synchronized void invalidate() {
        cached = null;
    }

    /**
     * Where apps run right now, read fresh: what a start and a platform stop are checked against. A listing that fails
     * is not "nothing runs": the answer is a 503 naming the command, and nothing is started or stopped.
     */
    public List<Where> runningNow() {
        var probes = new Probing();
        try {
            var raw = raw(probes, true);
            if (raw.unreadable() != null) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "can't tell which showcase app is running: "
                        + raw.unreadable() + ". Nothing was started or stopped; try again once it answers");
            }
            return where(raw);
        } finally {
            probes.log("check");
        }
    }

    /** The repositories of the images present (for "Rebuild images": off when an app's images exist). */
    public Set<String> images() {
        if (System.nanoTime() - imagesAt > properties.statsInterval().toNanos()) {
            var probes = new Probing();
            var out = probes.run(commands.dockerImages());
            if (out.ok()) {
                images = Probes.images(out.out());
            }
            imagesAt = System.nanoTime();
            probes.log("images");
        }
        return images;
    }

    private State withAction(State state) {
        var action = actions.running().map(a -> a.view(false)).orElse(null);
        return new State(state.at(), state.docker(), state.dockerError(), state.k3d(), state.running(),
                state.violation(), action);
    }

    /**
     * What the tools say, read once per reading: compose projects, the k3d cluster, Helm releases. {@code unreadable}:
     * the first listing that failed (its command and why), or null when all answered.
     */
    private record Raw(List<Probes.ComposeProject> projects, Probes.Cluster cluster, List<Probes.Release> releases,
                       String unreadable) {
    }

    private Raw raw(Probing probes, boolean docker) {
        if (!docker) {
            return new Raw(List.of(), null, List.of(), null);
        }
        String unreadable = null;
        var ls = probes.run(commands.composeLs());
        var projects = ls.ok() ? Probes.composeLs(ls.out()) : List.<Probes.ComposeProject>of();
        if (!ls.ok()) {
            unreadable = failed(commands.composeLs(), ls);
        }
        Probes.Cluster cluster = null;
        List<Probes.Release> releases = List.of();
        if (executables.has("k3d")) {
            var list = probes.run(commands.k3dClusters());
            cluster = list.ok() ? Probes.k3dCluster(list.out(), "showcase").orElse(null) : null;
            if (!list.ok() && unreadable == null) {
                unreadable = failed(commands.k3dClusters(), list);
            }
            if (cluster != null && cluster.running()) {
                if (!executables.has("helm")) {
                    unreadable = unreadable != null ? unreadable : "the k3d cluster runs, but helm is not installed";
                } else {
                    var helm = probes.run(commands.helmList());
                    releases = helm.ok() ? Probes.helmList(helm.out()) : List.of();
                    if (!helm.ok() && unreadable == null) {
                        unreadable = failed(commands.helmList(), helm);
                    }
                }
            }
        }
        return new Raw(projects, cluster, releases, unreadable);
    }

    private static String failed(Command command, ProcessRunner.Captured result) {
        var why = result.timedOut() ? "no answer in time" : result.truncated() ? "its answer was too long"
                : firstLine(result.err(), "exit " + result.exitCode());
        return command.displayLine() + " failed (" + why + ")";
    }

    private State read() {
        var probes = new Probing();
        try {
            var info = probes.run(commands.dockerInfo());
            var docker = info.ok();
            refreshStatsInBackground();
            var raw = raw(probes, docker);
            var running = new ArrayList<RunningApp>();
            for (var where : where(raw)) {
                running.add(details(probes, where));
            }
            running.sort(Comparator.comparing(RunningApp::id));
            var error = docker ? null : (info.timedOut() ? "docker didn't answer within "
                    + properties.timeouts().probe().toSeconds() + " s" : firstLine(info.err(), "Docker is not running"));
            return new State(Instant.now(), docker, error, platform(raw), List.copyOf(running), running.size() > 1,
                    null);
        } finally {
            probes.log("poll");
        }
    }

    private static List<Where> where(Raw raw) {
        var result = new ArrayList<Where>();
        for (var project : raw.projects()) {
            if (project.name().startsWith("showcase-") && project.running()) {
                result.add(new Where(project.name().substring("showcase-".length()), Env.LOCAL));
            }
        }
        raw.releases().stream()
                .map(Probes.Release::namespace)
                .filter(ns -> ns.startsWith("showcase-"))
                .distinct()
                .forEach(ns -> result.add(new Where(ns.substring("showcase-".length()), Env.K3D)));
        return result;
    }

    private Platform platform(Raw raw) {
        var operators = new LinkedHashMap<String, Boolean>();
        OPERATORS.values().stream().sorted().forEach(name -> operators.put(name, false));
        for (var release : raw.releases()) {
            var expected = OPERATORS.get(release.namespace());
            if (release.name().equals(expected)) {
                operators.put(expected, "deployed".equals(release.status()));
            }
        }
        var node = stats.get(K3D_NODE);
        var cluster = raw.cluster();
        return new Platform(cluster != null, cluster != null && cluster.running(), operators,
                node == null ? null : node.usedBytes(), node == null ? null : node.limitBytes());
    }

    private RunningApp details(Probing probes, Where where) {
        var title = catalog.app(where.id()).map(Catalog.App::title).orElse(where.id());
        var parts = new ArrayList<Part>();
        Instant since = null;
        if (catalog.app(where.id()).isPresent()) {
            if (where.env() == Env.LOCAL) {
                since = localParts(probes, where.id(), parts);
            } else {
                since = podParts(probes, where.id(), parts);
            }
        }
        var health = this.health.check(where.id(), where.env());
        var memory = parts.stream().map(Part::memBytes).filter(Objects::nonNull).reduce(Long::sum).orElse(null);
        var links = where.env() == Env.LOCAL
                ? new Links(properties.localEntry(), "http://localhost:" + (catalog.contents().portBase() + 30),
                        properties.localEntry() + "/swagger-ui.html")
                : new Links("http://" + where.id() + ".localhost:38080", "http://jaeger.localhost:38080",
                        "http://" + where.id() + ".localhost:38080/swagger-ui.html");
        return new RunningApp(where.id(), title, where.env(), health, since, List.copyOf(parts), memory, links);
    }

    private Instant localParts(Probing probes, String id, List<Part> parts) {
        var ps = probes.run(commands.composePs(id));
        if (!ps.ok()) {
            return null;
        }
        var containers = Probes.composePs(ps.out());
        Map<String, Probes.Inspected> inspected = Map.of();
        var ids = containers.stream().map(Probes.Container::id).filter(i -> i.matches("^[0-9a-f]{12,64}$")).toList();
        if (!ids.isEmpty()) {
            var out = probes.run(commands.inspect(ids));
            if (out.ok()) {
                inspected = Probes.inspect(out.out());
            }
        }
        Instant since = null;
        for (var c : containers) {
            var info = inspected.get(c.name());
            var mem = stats.get(c.name());
            parts.add(new Part(c.name(), c.service(), c.state(), c.health(), info == null ? null : info.restarts(),
                    mem == null ? null : mem.usedBytes(), mem == null ? null : mem.limitBytes()));
            if (info != null && info.startedAt() != null && "running".equals(c.state())
                    && (since == null || info.startedAt().isBefore(since))) {
                since = info.startedAt();
            }
        }
        parts.sort(Comparator.comparing(Part::name));
        return since;
    }

    private Instant podParts(Probing probes, String id, List<Part> parts) {
        var out = probes.run(commands.pods(id));
        if (!out.ok()) {
            return null;
        }
        var top = probes.run(commands.topPods(id));
        Map<String, Long> memory = top.ok() ? Probes.topPods(top.out()) : Map.of();
        Instant since = null;
        for (var pod : Probes.pods(out.out())) {
            parts.add(new Part(pod.name(), pod.service(), pod.phase(), pod.ready() ? "ready" : "not ready",
                    pod.restarts(), memory.get(pod.name()), pod.limitBytes()));
            if (pod.startedAt() != null && (since == null || pod.startedAt().isBefore(since))) {
                since = pod.startedAt();
            }
        }
        parts.sort(Comparator.comparing(Part::name));
        return since;
    }

    /** {@code docker stats} takes a couple of seconds: sampled in the background, at most every stats interval. */
    private void refreshStatsInBackground() {
        if (System.nanoTime() - statsAt < properties.statsInterval().toNanos() || !statsRunning.compareAndSet(false, true)) {
            return;
        }
        Thread.ofVirtual().start(() -> {
            var probes = new Probing();
            try {
                var out = probes.run(commands.dockerStats());
                // a failed sample clears the last one: old numbers are never shown as current
                stats = out.ok() ? Probes.stats(out.out()) : Map.of();
                statsAt = System.nanoTime();
            } finally {
                statsRunning.set(false);
                probes.log("stats");
            }
        });
    }

    private static String firstLine(String text, String fallback) {
        if (text == null || text.isBlank()) {
            return fallback;
        }
        return text.lines().findFirst().orElse(fallback);
    }

    /** The probes of one reading, logged as one row of the command log. */
    private final class Probing {
        private final List<CommandLog.Run> runs = Collections.synchronizedList(new ArrayList<>());

        ProcessRunner.Captured run(Command command) {
            var result = runner.capture(command);
            runs.add(new CommandLog.Run(command.displayLine(), result.exitCode(), result.duration().toMillis(),
                    result.timedOut()));
            return result;
        }

        void log(String kind) {
            if (!runs.isEmpty()) {
                commandLog.record(kind, null, runs);
            }
        }
    }

    /** For the start check: describes every place something runs, e.g. "webhooks (local)". */
    public static List<String> describe(List<Where> where) {
        return where.stream().map(Where::describe).toList();
    }
}
