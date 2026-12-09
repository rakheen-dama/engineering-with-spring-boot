package com.engineeringwithspringboot.temporal.deploys;

import static com.engineeringwithspringboot.temporal.web.Strategies.pick;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Episode 10 by hand: launch release 1, start an order, deploy release 2, dispatch the order. */
@RestController
@RequestMapping("/releases/{name}")
class ReleaseController {

    private final Map<String, DeployStrategy> strategies;
    private final Deployments deployments;
    private final Map<String, Release> releases = new ConcurrentHashMap<>();

    ReleaseController(Map<String, DeployStrategy> strategies, Deployments deployments) {
        this.strategies = strategies;
        this.deployments = deployments;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, String> launch(@PathVariable String name, @RequestParam String strategy) {
        var release = pick(strategies, strategy).open(name);
        if (releases.putIfAbsent(name, release) != null) throw new ResponseStatusException(HttpStatus.CONFLICT, name + " exists");
        release.launch();
        return Map.of("taskQueue", release.taskQueue());
    }

    @PostMapping("/orders/{orderId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, String> order(@PathVariable String name, @PathVariable String orderId) {
        return Map.of("workflowId", release(name).startOrder(orderId));
    }

    @PostMapping("/orders/{orderId}/dispatched")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void dispatched(@PathVariable String name, @PathVariable String orderId) {
        release(name).dispatched(orderId);
    }

    @PostMapping("/deploy")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void deploy(@PathVariable String name) {
        release(name).deploy();
    }

    /** For a pinned deployment: each version's status and drainage, as Temporal reports them. */
    @GetMapping
    List<String> versions(@PathVariable String name) {
        if (!(release(name) instanceof PinnedRelease pinned)) return List.of("unversioned task queue");
        return deployments.describe(pinned.deploymentName()).map(d -> d.getVersionSummariesList().stream()
                .map(v -> v.getDeploymentVersion().getBuildId() + " " + v.getStatus().name().replace("WORKER_DEPLOYMENT_VERSION_STATUS_", "")
                        + " " + v.getDrainageStatus().name().replace("VERSION_DRAINAGE_STATUS_", ""))
                .toList()).orElse(List.of());
    }

    /** Stops every worker process of this release. */
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void close(@PathVariable String name) {
        var release = releases.remove(name);
        if (release != null) release.close();
    }

    private Release release(String name) {
        var release = releases.get(name);
        if (release == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no release " + name);
        return release;
    }
}
