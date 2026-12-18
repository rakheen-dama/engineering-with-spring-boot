package com.engineeringwithspringboot.showcase.dashboard.exec;

import com.engineeringwithspringboot.showcase.dashboard.ApiException;
import com.engineeringwithspringboot.showcase.dashboard.DashboardProperties;
import com.engineeringwithspringboot.showcase.dashboard.catalog.Catalog;
import com.engineeringwithspringboot.showcase.dashboard.catalog.ShowcaseRoot;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * The allow-list: every command the dashboard can run is built here, as an argv array, and nowhere else.
 *
 * <ul>
 *   <li>Actions: an app's {@code run.sh up [--replace] [--no-build] | down | reset} (local), its
 *       {@code deploy/k3d.sh} with the same verbs (k3d), and {@code k3d/platform.sh up | down}.</li>
 *   <li>Read-only probes: {@code docker info / compose ls / compose ps / inspect / stats / images / compose logs},
 *       {@code helm list}, {@code kubectl get pods / top pods / logs}, {@code k3d cluster list}. Every Kubernetes
 *       command names {@code dashboard.kube-context}, never the current context.</li>
 * </ul>
 *
 * An app id must be well-formed and in the catalogue; a script path is the app's folder plus a fixed name, resolved to
 * its real path (symlinks followed), and must stay inside that folder, be a regular file and be executable.
 */
@Component
public class Commands {

    public enum Verb { UP, DOWN, RESET }

    private static final Pattern SERVICE = Pattern.compile("^[a-z0-9][a-z0-9-]{0,62}$");

    private final ShowcaseRoot root;
    private final Catalog catalog;
    private final Executables executables;
    private final DashboardProperties properties;

    public Commands(ShowcaseRoot root, Catalog catalog, Executables executables, DashboardProperties properties) {
        this.root = root;
        this.catalog = catalog;
        this.executables = executables;
        this.properties = properties;
    }

    /**
     * The line an app's start script prints, exactly, right before it first changes that app's own containers or
     * releases ({@code templates/run.sh}, {@code deploy/k3d.sh}; the contract is in {@code showcase/CLAUDE.md}). A start
     * that fails without it left whatever was running before untouched.
     */
    public static String deployMarker(String id, Env env) {
        return "showcase:deploy-begins " + id + " " + env.key();
    }

    // ── actions ──────────────────────────────────────────────────────────────

    /** {@code run.sh <verb>} or {@code deploy/k3d.sh <verb>}; flags only for {@code up}. */
    public Command app(String id, Env env, Verb verb, boolean replace, boolean build) {
        var script = script(id, env).orElseThrow(() -> ApiException.unprocessable(
                id + " can't run " + env.key() + " yet: it has no " + scriptName(env)));
        var args = new ArrayList<String>();
        args.add(verb.name().toLowerCase());
        if (verb == Verb.UP) {
            if (replace) {
                args.add("--replace");
            }
            if (!build) {
                args.add("--no-build");
            }
        }
        var timeouts = properties.timeouts();
        var timeout = switch (verb) {
            case UP -> env == Env.LOCAL ? timeouts.upLocal() : timeouts.upK3d();
            case DOWN -> timeouts.down();
            case RESET -> timeouts.reset();
        };
        return script(script, args, timeout);
    }

    /** {@code k3d/platform.sh up} (create or start the cluster and its operators) or {@code down} (stop it). */
    public Command platform(boolean up) {
        var script = confined(root.showcase().resolve("k3d"), "platform.sh")
                .orElseThrow(() -> ApiException.unprocessable("showcase/k3d/platform.sh is missing"));
        return script(script, List.of(up ? "up" : "down"),
                up ? properties.timeouts().platformUp() : properties.timeouts().platformDown());
    }

    /** The script an app runs in this environment, if it has one (and it passes the confinement checks). */
    public Optional<Path> script(String id, Env env) {
        var app = catalog.app(id).orElseThrow(() -> ApiException.notFound("no app " + quote(id) + " in the catalogue"));
        return confined(root.showcase().resolve(app.id()), scriptName(env));
    }

    private static String scriptName(Env env) {
        return env == Env.LOCAL ? "run.sh" : "deploy/k3d.sh";
    }

    /** The last 200 lines of the app's logs, captured into a failed start's output before its cleanup. */
    public Command cleanupLogs(String id, Env env) {
        requireId(id);
        return env == Env.LOCAL
                ? tool("docker", properties.timeouts().cleanupLogs(),
                        "compose", "-p", "showcase-" + id, "logs", "--no-color", "--tail", "200")
                : kubectl(properties.timeouts().cleanupLogs(), "-n", "showcase-" + id, "logs", "--tail", "200",
                        "--prefix", "--all-containers", "--max-log-requests", "12", "-l", "app.kubernetes.io/name");
    }

    /** Follows the running app's logs (a log tail; the process is killed when the viewer goes away). */
    public Command followLogs(String id, Env env, String service) {
        requireId(id);
        if (service != null && !service.isEmpty() && !SERVICE.matcher(service).matches()) {
            throw ApiException.unprocessable("not a service name: " + quote(service));
        }
        var hasService = service != null && !service.isEmpty();
        var forever = Duration.ofHours(2);
        if (env == Env.LOCAL) {
            var args = new ArrayList<>(List.of("compose", "-p", "showcase-" + id, "logs", "-f", "--no-color", "--tail", "200"));
            if (hasService) {
                args.add(service);
            }
            return tool("docker", forever, args.toArray(String[]::new));
        }
        return kubectl(forever, "-n", "showcase-" + id, "logs", "-f", "--tail", "100", "--prefix", "--all-containers",
                "--max-log-requests", "12", "-l", "app.kubernetes.io/name" + (hasService ? "=" + service : ""));
    }

    // ── read-only probes ─────────────────────────────────────────────────────

    public Command dockerInfo() {
        return probe("docker", "info", "--format", "{{.ServerVersion}}");
    }

    public Command composeLs() {
        return probe("docker", "compose", "ls", "-a", "--format", "json");
    }

    public Command composePs(String id) {
        requireId(id);
        return probe("docker", "compose", "-p", "showcase-" + id, "ps", "-a", "--format", "json");
    }

    public Command inspect(List<String> containerIds) {
        var args = new ArrayList<String>(List.of("inspect"));
        for (var containerId : containerIds) {
            if (!containerId.matches("^[0-9a-f]{12,64}$")) {
                throw new IllegalArgumentException("not a container id: " + containerId);
            }
            args.add(containerId);
        }
        return probe("docker", args.toArray(String[]::new));
    }

    public Command dockerStats() {
        return probe("docker", "stats", "--no-stream", "--format", "{{json .}}");
    }

    public Command dockerImages() {
        return probe("docker", "images", "--format", "{{.Repository}}");
    }

    public Command k3dClusters() {
        return probe("k3d", "cluster", "list", "-o", "json");
    }

    public Command helmList() {
        return tool("helm", properties.timeouts().probe(), "list", "-A", "-o", "json", "--kube-context",
                properties.kubeContext());
    }

    public Command pods(String id) {
        requireId(id);
        return kubectl(properties.timeouts().probe(), "-n", "showcase-" + id, "get", "pods", "-o", "json");
    }

    public Command topPods(String id) {
        requireId(id);
        return kubectl(properties.timeouts().probe(), "-n", "showcase-" + id, "top", "pods", "--no-headers");
    }

    // ── building blocks ──────────────────────────────────────────────────────

    private Command probe(String tool, String... args) {
        return tool(tool, properties.timeouts().probe(), args);
    }

    private Command kubectl(Duration timeout, String... args) {
        var all = new ArrayList<String>(List.of("--context", properties.kubeContext()));
        all.addAll(List.of(args));
        return tool("kubectl", timeout, all.toArray(String[]::new));
    }

    private Command tool(String name, Duration timeout, String... args) {
        var argv = new ArrayList<String>();
        argv.add(executables.resolve(name).toString());
        argv.addAll(List.of(args));
        var display = new ArrayList<String>();
        display.add(name);
        display.addAll(List.of(args));
        return new Command(argv, root.repo(), timeout, display);
    }

    private Command script(Path script, List<String> args, Duration timeout) {
        var argv = new ArrayList<String>();
        argv.add(script.toString());
        argv.addAll(args);
        var display = new ArrayList<String>();
        display.add(root.repo().relativize(script).toString());
        display.addAll(args);
        return new Command(argv, script.getParent(), timeout, display);
    }

    /** {@code dir/name} as a real path, if it exists inside {@code dir} (after symlinks) as an executable file. */
    static Optional<Path> confined(Path dir, String name) {
        try {
            var candidate = dir.resolve(name);
            if (!Files.exists(candidate)) {
                return Optional.empty();
            }
            var real = candidate.toRealPath();
            var realDir = dir.toRealPath();
            if (!real.startsWith(realDir) || !Files.isRegularFile(real) || !Files.isExecutable(real)) {
                return Optional.empty();
            }
            return Optional.of(real);
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private void requireId(String id) {
        if (catalog.app(id).isEmpty()) {
            throw ApiException.notFound("no app " + quote(id) + " in the catalogue");
        }
    }

    private static String quote(String value) {
        if (value == null) {
            return "(none)";
        }
        var shown = value.length() > 60 ? value.substring(0, 60) + "…" : value;
        return "'" + shown.replaceAll("\\p{Cntrl}", "?") + "'";
    }
}
