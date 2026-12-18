package com.engineeringwithspringboot.showcase.dashboard.scripts;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.dashboard.exec.Commands;
import com.engineeringwithspringboot.showcase.dashboard.exec.Env;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The real start scripts the dashboard relies on ({@code templates/run.sh} and webhooks' {@code deploy/k3d.sh}), copied
 * into a small repo and run against stand-in docker, helm, kubectl, k3d and gradlew. They must say when they begin to
 * change an app, and never read "can't tell" as "nothing is there".
 */
class AppScriptsTest {

    private static final Path SHOWCASE = Path.of("../..").toAbsolutePath().normalize();

    @TempDir
    Path base;
    private Path repo;
    private Path bin;
    private Path state;

    record Result(int exit, List<String> output) {
        String text() {
            return String.join("\n", output);
        }
    }

    @BeforeEach
    void write() throws IOException {
        repo = base.resolve("repo");
        bin = base.resolve("bin");
        state = Files.createDirectories(base.resolve("state"));
        copy("templates/run.sh");
        copy("webhooks/deploy/k3d.sh");
        script(repo.resolve("showcase/k3d/platform.sh"), "exit 0");
        script(repo.resolve("gradlew"), "echo gradlew >> $S/calls; [ ! -f $S/build-fails ]");
        Files.createDirectories(repo.resolve("showcase/demo"));
        Files.writeString(repo.resolve("showcase/demo/.env"), "");
        script(repo.resolve("showcase/demo/run.sh"), """
                APP_ID=demo
                APP_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
                IMAGES=app
                HEALTH_URL=http://localhost:1/health
                URLS="UI|http://localhost:1"
                source "$APP_DIR/../templates/run.sh"
                showcase_main "$@"
                """);
        script(bin.resolve("curl"), "echo '{\"status\":\"UP\"}'");
        script(bin.resolve("docker"), """
                echo "docker $*" >> $S/calls
                case "$*" in
                  "compose ls"*) echo '[]' ;;
                  "ps "*) if [ -f $S/docker-ps-fails ]; then echo "error during connect" >&2; exit 1; fi
                          if [ -f $S/k3d-nodes ]; then echo abcdef123456; fi ;;
                  "compose "*" up "*) echo "COMPOSE UP"; [ ! -f $S/deploy-fails ] ;;
                esac
                """);
        script(bin.resolve("helm"), """
                echo "helm $*" >> $S/calls
                case " $* " in
                  *" list "*" -q "*) printf 'eg\\ncnpg\\nstrimzi\\n' ;;
                  *" list "*) if [ -f $S/helm-fails ]; then echo "Error: cluster unreachable" >&2; exit 1; fi
                              if [ -f $S/releases ]; then cat $S/releases; else echo '[]'; fi ;;
                  *" status "*) echo "Error: release: not found" >&2; exit 1 ;;
                  *" upgrade "*) echo "HELM UPGRADE" >&2; [ ! -f $S/deploy-fails ] ;;
                esac
                """);
        script(bin.resolve("kubectl"), """
                echo "kubectl $*" >> $S/calls
                case " $* " in
                  *" get crd "*) if [ -f $S/crd-lookup-fails ]; then echo "Unable to connect to the server" >&2; exit 1; fi
                                 [ -f $S/crd-absent ] || echo customresourcedefinition/kafkas.kafka.strimzi.io ;;
                  *" get kafka"*) if [ -f $S/kafka-lookup-fails ]; then echo "Unable to connect to the server" >&2; exit 1; fi
                                  [ -f $S/kafka-absent ] || echo kafka.kafka.strimzi.io/webhooks ;;
                esac
                """);
    }

    private void copy(String file) throws IOException {
        var target = repo.resolve("showcase").resolve(file);
        Files.createDirectories(target.getParent());
        Files.copy(SHOWCASE.resolve(file), target);
        Files.setPosixFilePermissions(target, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    private void script(Path path, String body) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, "#!/usr/bin/env bash\nS=" + state + "\n" + body + "\n");
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    private void set(String... flags) throws IOException {
        for (var flag : flags) {
            Files.writeString(state.resolve(flag), "");
        }
    }

    private void withK3d() throws IOException {
        script(bin.resolve("k3d"), "echo \"k3d $*\" >> $S/calls");
    }

    /** The PATH holds the stand-ins and the system's own tools: k3d is there only when a test adds it. */
    private Result run(String script, String... args) throws Exception {
        var argv = new java.util.ArrayList<>(List.of(repo.resolve("showcase").resolve(script).toString()));
        argv.addAll(List.of(args));
        var out = base.resolve("out.txt");
        var builder = new ProcessBuilder(argv).redirectErrorStream(true).redirectOutput(out.toFile());
        builder.environment().put("PATH", bin + ":/usr/bin:/bin");
        var process = builder.start();
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("timed out: " + Files.readString(out));
        }
        return new Result(process.exitValue(), Files.readAllLines(out));
    }

    private List<String> calls() throws IOException {
        var file = state.resolve("calls");
        return Files.exists(file) ? Files.readAllLines(file) : List.of();
    }

    private int call(String part) throws IOException {
        var calls = calls();
        for (int i = 0; i < calls.size(); i++) {
            if (calls.get(i).contains(part)) {
                return i;
            }
        }
        return -1;
    }

    // ── the deploy marker ───────────────────────────────────────────────────

    @Test
    void runShSaysWhenItBeginsToChangeTheApp() throws Exception {
        var marker = Commands.deployMarker("demo", Env.LOCAL);
        set("build-fails");
        var build = run("demo/run.sh", "up");
        assertThat(build.exit()).isNotZero();
        assertThat(build.output()).doesNotContain(marker);
        assertThat(call(" up -d")).isEqualTo(-1);

        Files.delete(state.resolve("build-fails"));
        set("deploy-fails");
        var deploy = run("demo/run.sh", "up");
        assertThat(deploy.exit()).isNotZero();
        assertThat(deploy.output()).containsSubsequence(marker, "COMPOSE UP");
    }

    @Test
    void k3dShSaysWhenItBeginsToChangeTheApp() throws Exception {
        withK3d();
        var marker = Commands.deployMarker("webhooks", Env.K3D);
        set("build-fails");
        var build = run("webhooks/deploy/k3d.sh", "up");
        assertThat(build.exit()).isNotZero();
        assertThat(build.output()).doesNotContain(marker);
        assertThat(call(" upgrade ")).isEqualTo(-1);

        Files.delete(state.resolve("build-fails"));
        set("deploy-fails");
        var deploy = run("webhooks/deploy/k3d.sh", "up");
        assertThat(deploy.exit()).isNotZero();
        assertThat(deploy.output()).containsSubsequence(marker, "HELM UPGRADE");
    }

    // ── "can't tell" is never "nothing runs" ────────────────────────────────

    @Test
    void theClusterIsFoundByItsContainersEvenWithoutK3dOnThePath() throws Exception {
        set("k3d-nodes", "helm-fails");
        var unreadable = run("demo/run.sh", "up", "--no-build");
        assertThat(unreadable.exit()).isNotZero();
        assertThat(unreadable.text()).contains("can't tell");

        Files.delete(state.resolve("helm-fails"));
        Files.writeString(state.resolve("releases"), "[{\"name\":\"webhooks\",\"namespace\":\"showcase-webhooks\"}]");
        var other = run("demo/run.sh", "up", "--no-build");
        assertThat(other.exit()).isNotZero();
        assertThat(other.text()).contains("another showcase app is running: k3d showcase-webhooks/webhooks");
        assertThat(call(" up -d")).isEqualTo(-1);
    }

    @Test
    void aFailedContainerListingStopsTheStart() throws Exception {
        set("docker-ps-fails");
        var up = run("demo/run.sh", "up", "--no-build");
        assertThat(up.exit()).isNotZero();
        assertThat(up.text()).contains("can't tell");
        assertThat(call(" up -d")).isEqualTo(-1);
    }

    @Test
    void noClusterContainersMeansNothingRunsThere() throws Exception {
        set("helm-fails");
        assertThat(run("demo/run.sh", "up", "--no-build").exit()).isZero();
        assertThat(call(" up -d")).isNotNegative();
    }

    // ── k3d.sh down ─────────────────────────────────────────────────────────

    @Test
    void downDeletesTheTopicsBeforeTheDataStores() throws Exception {
        assertThat(run("webhooks/deploy/k3d.sh", "down").exit()).isZero();
        assertThat(call("delete kafkatopic")).isNotNegative().isLessThan(call("uninstall webhooks-data"));
    }

    @Test
    void downSkipsTheTopicsOnlyWhenKafkaIsConfirmedAbsent() throws Exception {
        for (var absent : List.of("kafka-absent", "crd-absent")) {
            Files.deleteIfExists(state.resolve("calls"));
            set(absent);
            assertThat(run("webhooks/deploy/k3d.sh", "down").exit()).as(absent).isZero();
            assertThat(call("delete kafkatopic")).as(absent).isEqualTo(-1);
            assertThat(call("uninstall webhooks-data")).as(absent).isNotNegative();
            Files.delete(state.resolve(absent));
        }
    }

    @Test
    void downKeepsTheDataStoresWhenItCantTellWhetherKafkaIsThere() throws Exception {
        for (var failure : List.of("kafka-lookup-fails", "crd-lookup-fails")) {
            Files.deleteIfExists(state.resolve("calls"));
            set(failure);
            var down = run("webhooks/deploy/k3d.sh", "down");
            assertThat(down.exit()).as(failure).isNotZero();
            assertThat(down.text()).as(failure).contains("Unable to connect to the server", "webhooks-data was kept");
            assertThat(call("uninstall webhooks-data")).as(failure).isEqualTo(-1);
            assertThat(run("webhooks/deploy/k3d.sh", "reset").exit()).as(failure + ", reset").isNotZero();
            assertThat(call("delete namespace")).as(failure).isEqualTo(-1);
            Files.delete(state.resolve(failure));
        }
    }
}
