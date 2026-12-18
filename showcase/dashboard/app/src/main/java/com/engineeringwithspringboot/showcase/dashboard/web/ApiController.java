package com.engineeringwithspringboot.showcase.dashboard.web;

import com.engineeringwithspringboot.showcase.dashboard.ApiException;
import com.engineeringwithspringboot.showcase.dashboard.actions.Action;
import com.engineeringwithspringboot.showcase.dashboard.actions.Actions;
import com.engineeringwithspringboot.showcase.dashboard.catalog.AppFiles;
import com.engineeringwithspringboot.showcase.dashboard.catalog.Catalog;
import com.engineeringwithspringboot.showcase.dashboard.catalog.ShowcaseRoot;
import com.engineeringwithspringboot.showcase.dashboard.exec.CommandLog;
import com.engineeringwithspringboot.showcase.dashboard.exec.Commands;
import com.engineeringwithspringboot.showcase.dashboard.exec.Env;
import com.engineeringwithspringboot.showcase.dashboard.exec.Executables;
import com.engineeringwithspringboot.showcase.dashboard.state.StateService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The dashboard's API: the catalogue, the state, and the actions (start, stop, reset, platform). Every action is built by
 * {@link Commands} from validated values and run by {@link Actions}, one at a time.
 */
@RestController
@RequestMapping("/api")
@Validated
class ApiController {

    record StartRequest(@NotNull @Pattern(regexp = "local|k3d") String env, boolean replace, boolean build) {
    }

    record EnvRequest(@NotNull @Pattern(regexp = "local|k3d") String env) {
    }

    record Accepted(String actionId) {
    }

    record CatalogApp(String id, String title, String type, String source, String status, String lessonUrl,
                      String localPath, boolean canRunLocal, boolean canRunK3d, boolean imagesPresent, AppFiles.Qa qa,
                      List<String> docs) {
    }

    record CatalogView(String repoUrl, List<CatalogApp> apps) {
    }

    record Meta(String repo, String path, String kubeContext, String healthPath) {
    }

    private final Catalog catalog;
    private final AppFiles files;
    private final Commands commands;
    private final Actions actions;
    private final StateService state;
    private final CommandLog commandLog;
    private final ShowcaseRoot root;
    private final Executables executables;
    private final com.engineeringwithspringboot.showcase.dashboard.DashboardProperties properties;

    ApiController(Catalog catalog, AppFiles files, Commands commands, Actions actions, StateService state,
                  CommandLog commandLog, ShowcaseRoot root, Executables executables,
                  com.engineeringwithspringboot.showcase.dashboard.DashboardProperties properties) {
        this.catalog = catalog;
        this.files = files;
        this.commands = commands;
        this.actions = actions;
        this.state = state;
        this.commandLog = commandLog;
        this.root = root;
        this.executables = executables;
        this.properties = properties;
    }

    @GetMapping("/catalog")
    CatalogView catalog() {
        var contents = catalog.contents();
        var images = imagesSafely();
        var apps = contents.apps().stream().map(app -> {
            var lesson = contents.repoUrl().isBlank() || app.source().isBlank() ? null
                    : contents.repoUrl() + "/tree/main/" + app.source();
            return new CatalogApp(app.id(), app.title(), app.type(), app.source(), app.status(), lesson,
                    app.source().isBlank() ? null : root.repo().resolve(app.source()).toString(),
                    commands.script(app.id(), Env.LOCAL).isPresent(), commands.script(app.id(), Env.K3D).isPresent(),
                    images.stream().anyMatch(r -> r.startsWith("showcase-" + app.id() + "/")),
                    files.qa(app.id()).orElse(null), files.available(app.id()));
        }).toList();
        return new CatalogView(contents.repoUrl(), apps);
    }

    private java.util.Set<String> imagesSafely() {
        try {
            return state.images();
        } catch (ApiException e) {
            return java.util.Set.of();      // docker missing: no images
        }
    }

    @GetMapping("/state")
    StateService.State state() {
        return state.state();
    }

    @GetMapping("/meta")
    Meta meta() {
        return new Meta(root.repo().toString(), executables.pathValue(), properties.kubeContext(), properties.healthPath());
    }

    @GetMapping("/commands")
    List<CommandLog.Entry> commands() {
        return commandLog.recent();
    }

    /**
     * Starts an app. Refused with 409 while another app runs (locally or on k3d) unless {@code replace}: the UI asks
     * first, then sends replace, which becomes the script's own {@code --replace}.
     */
    @PostMapping("/apps/{id}/start")
    ResponseEntity<Accepted> start(@PathVariable String id, @Valid @RequestBody StartRequest request) {
        var env = env(request.env());
        var action = actions.start(() -> {
            var command = commands.app(requireApp(id), env, Commands.Verb.UP, request.replace(), request.build());
            var here = new StateService.Where(id, env);
            var now = state.runningNow();
            var others = now.stream().filter(w -> !w.equals(here)).toList();
            if (!others.isEmpty() && !request.replace()) {
                throw new ApiException(HttpStatus.CONFLICT, "another showcase app is running: "
                        + String.join(", ", StateService.describe(others)) + ". Starting " + id + " stops it first: "
                        + "send replace=true to confirm", Map.of("running", StateService.describe(others)));
            }
            return new Actions.Plan(id, env, "start", command, commands.cleanupLogs(id, env),
                    commands.app(id, env, Commands.Verb.DOWN, false, false), now.contains(here));
        });
        state.invalidate();
        return ResponseEntity.accepted().body(new Accepted(action.id()));
    }

    @PostMapping("/apps/{id}/stop")
    ResponseEntity<Accepted> stop(@PathVariable String id, @Valid @RequestBody EnvRequest request) {
        var env = env(request.env());
        var action = actions.start(() -> Actions.Plan.of(id, env, "stop",
                commands.app(requireApp(id), env, Commands.Verb.DOWN, false, false)));
        state.invalidate();
        return ResponseEntity.accepted().body(new Accepted(action.id()));
    }

    /** Stops the app and deletes its data (local volumes, or its k3d namespace). The UI asks for the id to be typed. */
    @PostMapping("/apps/{id}/reset")
    ResponseEntity<Accepted> reset(@PathVariable String id, @Valid @RequestBody EnvRequest request) {
        var env = env(request.env());
        var action = actions.start(() -> Actions.Plan.of(id, env, "reset",
                commands.app(requireApp(id), env, Commands.Verb.RESET, false, false)));
        state.invalidate();
        return ResponseEntity.accepted().body(new Accepted(action.id()));
    }

    /** {@code k3d/platform.sh up | down}; stopping the cluster is refused while an app runs on it. */
    @PostMapping("/platform/{verb}")
    ResponseEntity<Accepted> platform(@PathVariable String verb) {
        if (!verb.equals("up") && !verb.equals("down")) {
            throw ApiException.notFound("no platform action " + verb + " (up or down)");
        }
        var up = verb.equals("up");
        var action = actions.start(() -> {
            if (!up) {
                var onK3d = state.runningNow().stream().filter(w -> w.env() == Env.K3D).toList();
                if (!onK3d.isEmpty()) {
                    throw new ApiException(HttpStatus.CONFLICT, "stop " + String.join(", ", StateService.describe(onK3d))
                            + " before stopping the cluster", Map.of("running", StateService.describe(onK3d)));
                }
            }
            return Actions.Plan.of(null, Env.K3D, "platform " + verb, commands.platform(up));
        });
        state.invalidate();
        return ResponseEntity.accepted().body(new Accepted(action.id()));
    }

    @GetMapping("/actions")
    List<Action.View> actions() {
        return actions.recent().stream().map(a -> a.view(false)).toList();
    }

    @GetMapping("/actions/{id}")
    Action.View action(@PathVariable String id) {
        return actions.find(id).orElseThrow(() -> ApiException.notFound("no action " + id)).view(true);
    }

    @PostMapping("/actions/{id}/cancel")
    ResponseEntity<Accepted> cancel(@PathVariable String id) {
        var action = actions.find(id).orElseThrow(() -> ApiException.notFound("no action " + id));
        actions.cancel(action);
        return ResponseEntity.accepted().body(new Accepted(action.id()));
    }

    /** Markdown whatever the client accepts (the page asks for JSON first; errors are still ProblemDetails). */
    @GetMapping("/apps/{id}/docs/{doc}")
    ResponseEntity<String> doc(@PathVariable String id, @PathVariable String doc) {
        return ResponseEntity.ok().contentType(MARKDOWN).body(files.doc(requireApp(id), doc));
    }

    private static final MediaType MARKDOWN = MediaType.parseMediaType("text/markdown;charset=UTF-8");

    @GetMapping(value = "/apps/{id}/qa/latest", produces = MediaType.APPLICATION_JSON_VALUE)
    AppFiles.Report latestReport(@PathVariable String id) {
        return files.latestReport(requireApp(id));
    }

    private String requireApp(String id) {
        return catalog.app(id).orElseThrow(() -> ApiException.notFound("no app " + safe(id) + " in the catalogue")).id();
    }

    private static Env env(String value) {
        return Env.parse(value).orElseThrow(() -> ApiException.unprocessable("env must be local or k3d"));
    }

    private static String safe(String id) {
        var shown = id.length() > 60 ? id.substring(0, 60) + "…" : id;
        return "'" + shown.replaceAll("\\p{Cntrl}", "?") + "'";
    }
}
