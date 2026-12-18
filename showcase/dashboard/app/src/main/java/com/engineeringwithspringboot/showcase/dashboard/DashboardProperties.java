package com.engineeringwithspringboot.showcase.dashboard;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Everything the dashboard needs to know about this machine. Defaults are for the laptop; tests point {@code root} at a
 * fixture repo and {@code pathPrepend} at fake docker/helm/kubectl/k3d executables.
 *
 * @param root          the repo root (the folder holding {@code showcase/catalog.yaml}); empty: {@code SHOWCASE_ROOT},
 *                      else the first parent of the working directory that holds it
 * @param pathPrepend   folders put first on the PATH of every command (and searched first for executables)
 * @param kubeContext   the only Kubernetes context any command names
 * @param localEntry    where a locally running app answers (the catalogue's port base)
 * @param k3dGateway    the k3d load balancer; apps are reached there with {@code Host: <id>.localhost}
 * @param healthPath    the entry point's aggregated readiness ({@code showcase/CLAUDE.md}, "Health for run.sh")
 * @param outputCap     bytes of output kept per action (older lines are dropped with a marker)
 * @param history       actions kept in memory
 * @param stateCache    how long one reading of the state is reused (several tabs don't multiply probes)
 * @param statsInterval how often memory is sampled ({@code docker stats}, {@code kubectl top})
 * @param killGrace     after SIGTERM, how long a process tree gets before SIGKILL
 * @param timeouts      per command
 */
@ConfigurationProperties("dashboard")
public record DashboardProperties(
        @DefaultValue("") String root,
        @DefaultValue("") String pathPrepend,
        @DefaultValue("k3d-showcase") String kubeContext,
        @DefaultValue("http://localhost:31100") String localEntry,
        @DefaultValue("http://127.0.0.1:38080") String k3dGateway,
        @DefaultValue("/api/system/health") String healthPath,
        @DefaultValue("2097152") int outputCap,
        @DefaultValue("20") int history,
        @DefaultValue("2s") Duration stateCache,
        @DefaultValue("10s") Duration statsInterval,
        @DefaultValue("10s") Duration killGrace,
        @DefaultValue Timeouts timeouts) {

    public record Timeouts(
            @DefaultValue("15m") Duration upLocal,
            @DefaultValue("25m") Duration upK3d,
            @DefaultValue("5m") Duration down,
            @DefaultValue("5m") Duration reset,
            @DefaultValue("15m") Duration platformUp,
            @DefaultValue("5m") Duration platformDown,
            @DefaultValue("30s") Duration cleanupLogs,
            @DefaultValue("10s") Duration probe,
            @DefaultValue("3s") Duration health) {
    }
}
