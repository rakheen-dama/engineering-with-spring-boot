package com.engineeringwithspringboot.showcase.dashboard;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;

/**
 * A repo and a machine for tests, without Docker: {@code repo/showcase} with a catalogue and app scripts, and fake
 * {@code docker}, {@code helm}, {@code kubectl} and {@code k3d} in {@code bin/}. Everything keeps its state in files
 * under {@code state/} ({@code local-<id>}, {@code k3d-<id>}, {@code k3d-running}) and records each call: the apps'
 * scripts in {@code scripts.log}, the tools in {@code tools.log}. Knobs: {@code fail-up} (a start fails like a taken
 * port), {@code slow} (a start waits until the file is gone), {@code docker-down}.
 */
public final class FakeShowcase {

    public final Path base;
    public final Path repo;
    public final Path bin;
    public final Path state;

    private FakeShowcase(Path base) {
        this.base = base;
        this.repo = base.resolve("repo");
        this.bin = base.resolve("bin");
        this.state = base.resolve("state");
    }

    public static FakeShowcase create() {
        try {
            var fake = new FakeShowcase(Files.createTempDirectory("dashboard-fake").toRealPath());
            fake.write();
            return fake;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void write() throws IOException {
        Files.createDirectories(state);
        Files.createDirectories(bin);
        var showcase = repo.resolve("showcase");
        file(showcase.resolve("catalog.yaml"), """
                defaults:
                  port_base: 31100
                  repo_url: https://example.test/repo
                  some_new_key: ignored
                apps:
                  - id: webhooks
                    title: "Webhooks: a delivery system"
                    type: system-design
                    source: system-designs/webhooks
                    status: done
                    future_field: [1, 2]
                  - id: other
                    title: Other app
                    type: pattern
                    source: engineering-patterns/other
                    status: done
                  - id: planned
                    title: Planned app
                    type: pattern
                    source: engineering-patterns/planned
                    status: planned
                  - id: escape
                    title: A script that points outside its folder
                    type: pattern
                    source: x
                    status: done
                  - id: "../etc"
                    title: not an id
                """, false);
        appScript(showcase.resolve("webhooks/run.sh"), "webhooks", "local");
        appScript(showcase.resolve("webhooks/deploy/k3d.sh"), "webhooks", "k3d");
        appScript(showcase.resolve("other/run.sh"), "other", "local");
        file(showcase.resolve("webhooks/README.md"), "# Hookline\n\nThe webhooks showcase.\n", false);
        file(showcase.resolve("webhooks/qa/QA.md"), """
                # QA summary: webhooks

                **Latest runs:** 2026-12-17, after fix round 2. **8 of 8 journeys pass in both environments.**

                - details
                """, false);
        Files.createDirectories(showcase.resolve("planned"));
        // escape/run.sh is a symlink to a script outside the app's folder: never run
        var outside = file(base.resolve("outside.sh"), "#!/usr/bin/env bash\necho escaped >> " + state + "/escaped\n", true);
        Files.createDirectories(showcase.resolve("escape"));
        Files.createSymbolicLink(showcase.resolve("escape/run.sh"), outside);
        file(showcase.resolve("k3d/platform.sh"), """
                #!/usr/bin/env bash
                echo "platform.sh $*" >> %1$s/scripts.log
                case "$1" in up) touch %1$s/k3d-running ;; down) rm -f %1$s/k3d-running ;; esac
                echo "platform $1 done"
                """.formatted(state), true);
        tools();
    }

    private void appScript(Path path, String id, String env) throws IOException {
        var name = env.equals("local") ? "run.sh" : "deploy/k3d.sh";
        file(path, """
                #!/usr/bin/env bash
                S=%1$s
                echo "%2$s/%3$s $*" >> $S/scripts.log
                case "$1" in
                  up)
                    echo "starting %2$s (%4$s)"
                    while [ -f $S/slow ]; do sleep 0.05; done
                    if [ -f $S/fail-build ]; then echo "BUILD FAILED"; exit 1; fi
                    echo "showcase:deploy-begins %2$s %4$s"
                    if [ -f $S/fail-up ]; then echo "Error: Bind for 127.0.0.1:31120 failed: port is already allocated"; exit 1; fi
                    others=$(ls $S | grep -E '^(local|k3d)-' | grep -vx 'k3d-running' | grep -vx '%4$s-%2$s' || true)
                    if [ -n "$others" ]; then
                      case " $* " in
                        *" --replace "*) for o in $others; do rm -f $S/$o; echo "stopped $o"; done ;;
                        *) echo "another showcase app is running: $others"; exit 1 ;;
                      esac
                    fi
                    touch $S/%4$s-%2$s
                    echo "%2$s is up" ;;
                  down) rm -f $S/%4$s-%2$s; echo "stopped %2$s" ;;
                  reset) rm -f $S/%4$s-%2$s; echo "reset %2$s" ;;
                  *) echo "usage"; exit 2 ;;
                esac
                """.formatted(state, id, name, env), true);
    }

    private void tools() throws IOException {
        file(bin.resolve("docker"), """
                #!/usr/bin/env bash
                S=%1$s
                echo "docker $*" >> $S/tools.log
                case "$1" in
                  info) if [ -f $S/docker-down ]; then echo "Cannot connect to the Docker daemon" >&2; exit 1; fi; echo 28.5.1 ;;
                  compose)
                    if [ "$2" = ls ]; then
                      if [ -f $S/compose-ls-fails ]; then echo "error during connect: EOF" >&2; exit 1; fi
                      printf '['; sep=''
                      for f in $S/local-*; do [ -e "$f" ] || continue; id=${f##*/local-}
                        printf '%%s{"Name":"showcase-%%s","Status":"running(2)","ConfigFiles":"/x"}' "$sep" "$id"; sep=','; done
                      printf ']\\n'
                    elif [ "$4" = ps ]; then
                      printf '{"ID":"aaaaaaaaaaaa","Name":"%%s-gateway-1","Service":"gateway","State":"running","Health":""}\\n' "$3"
                      printf '{"ID":"bbbbbbbbbbbb","Name":"%%s-postgres-1","Service":"postgres","State":"running","Health":"healthy"}\\n' "$3"
                    elif [ "$4" = logs ]; then
                      echo "gateway-1  | started"; echo "postgres-1 | FATAL: could not bind"
                      if [ "$5" = -f ]; then echo $$ > $S/tail.pid; while true; do echo "gateway-1  | tick"; sleep 0.2; done; fi
                    fi ;;
                  inspect) echo '[{"Id":"aaaaaaaaaaaa1111","Name":"/showcase-webhooks-gateway-1","RestartCount":1,"State":{"StartedAt":"2026-12-17T22:13:40Z"}}]' ;;
                  stats) echo '{"Name":"showcase-webhooks-gateway-1","MemUsage":"200MiB / 384MiB"}'
                         echo '{"Name":"k3d-showcase-server-0","MemUsage":"4.5GiB / 12.65GiB"}' ;;
                  images) echo "showcase-webhooks/gateway"; echo "postgres" ;;
                esac
                """.formatted(state), true);
        file(bin.resolve("k3d"), """
                #!/usr/bin/env bash
                S=%1$s
                echo "k3d $*" >> $S/tools.log
                if [ -f $S/k3d-running ]; then r=1; else r=0; fi
                echo "[{\\"name\\":\\"showcase\\",\\"serversRunning\\":$r,\\"serversCount\\":1}]"
                """.formatted(state), true);
        file(bin.resolve("helm"), """
                #!/usr/bin/env bash
                S=%1$s
                echo "helm $*" >> $S/tools.log
                if [ -f $S/helm-fails ]; then echo "Error: Kubernetes cluster unreachable" >&2; exit 1; fi
                printf '[{"name":"eg","namespace":"envoy-gateway-system","status":"deployed"}'
                for f in $S/k3d-*; do [ -e "$f" ] || continue; id=${f##*/k3d-}; [ "$id" = running ] && continue
                  printf ',{"name":"%%s","namespace":"showcase-%%s","status":"deployed"}' "$id" "$id"; done
                printf ']\\n'
                """.formatted(state), true);
        file(bin.resolve("kubectl"), """
                #!/usr/bin/env bash
                S=%1$s
                echo "kubectl $*" >> $S/tools.log
                case " $* " in
                  *" get pods "*) echo '{"items":[{"metadata":{"name":"gateway-1","labels":{"app.kubernetes.io/name":"gateway"}},"spec":{"containers":[{"resources":{"limits":{"memory":"384Mi"}}}]},"status":{"phase":"Running","startTime":"2026-12-17T22:00:00Z","conditions":[{"type":"Ready","status":"True"}],"containerStatuses":[{"restartCount":0}]}}]}' ;;
                  *" top pods "*) echo "gateway-1   12m   201Mi" ;;
                  *" logs "*) echo "[pod/gateway-1/gateway] started" ;;
                esac
                """.formatted(state), true);
    }

    private static Path file(Path path, String text, boolean executable) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, text);
        if (executable) {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
        return path;
    }

    public void set(String knob, boolean on) {
        try {
            if (on) {
                Files.writeString(state.resolve(knob), "");
            } else {
                Files.deleteIfExists(state.resolve(knob));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public boolean has(String file) {
        return Files.exists(state.resolve(file));
    }

    public List<String> log(String name) {
        try {
            var file = state.resolve(name);
            return Files.exists(file) ? Files.readAllLines(file) : List.of();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Properties for components built by hand (unit tests). */
    public DashboardProperties properties() {
        return properties(Duration.ofSeconds(30));
    }

    public DashboardProperties properties(Duration upTimeout) {
        var t = new DashboardProperties.Timeouts(upTimeout, upTimeout, Duration.ofSeconds(30), Duration.ofSeconds(30),
                Duration.ofSeconds(30), Duration.ofSeconds(30), Duration.ofSeconds(10), Duration.ofSeconds(10),
                Duration.ofSeconds(2));
        return new DashboardProperties(repo.toString(), bin.toString(), "k3d-showcase", "http://localhost:1",
                "http://127.0.0.1:1", "/api/system/health", 64 * 1024, 20, Duration.ofMillis(1), Duration.ofSeconds(10),
                Duration.ofSeconds(1), t);
    }
}
