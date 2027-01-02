package com.engineeringwithspringboot.showcase.instagram.processing.image;

import com.engineeringwithspringboot.showcase.instagram.processing.support.Compose;
import com.engineeringwithspringboot.showcase.instagram.processing.support.FakePostService;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Infra;
import com.github.dockerjava.api.model.Capability;
import com.github.dockerjava.api.model.Volume;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.awaitility.Awaitility;
import org.springframework.web.client.RestClient;
import org.testcontainers.Testcontainers;
import org.testcontainers.containers.BindMode;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.ImageFromDockerfile;

/**
 * The service in its own image, as compose.yaml runs it: its user, its limits, a read-only system. Two things differ:
 * post-service is this JVM's, and in ffmpeg's place is a script that writes down each start before it starts the real one,
 * and that waits while there is a file called hold, once it was started as often as that says. So a test knows what ran, also across a kill.
 */
final class ServiceContainer {

    private static final int API = 31104;
    private static final int MANAGEMENT = 31154;

    private static final String SCRIPT = """
            #!/bin/sh
            case "$*" in
            *_pipe*)                                # a photo
                echo photo >> /work/photos.log
                cat /proc/$$/limits /proc/$$/oom_score_adj > /work/photo-limits
                echo "environment: $(tr '\\0' ' ' < /proc/$$/environ)" >> /work/photo-limits
                # What a stranger's file could make ffmpeg do, if it found a hole in it.
                { cat /proc/$PPID/environ; cat /proc/$PPID/maps; cat /proc/$PPID/auxv; } > /work/parents-secrets 2> /work/parents-no
                while [ -e /work/hold-photo ]; do /usr/bin/sleep 0.1; done
                ;;
            *piece.m3u8*)
                echo "$*" >> /work/pieces.log
                cat /proc/$$/limits /proc/$$/oom_score_adj > /work/limits
                echo "environment: $(tr '\\0' ' ' < /proc/$$/environ)" >> /work/limits
                # As many starts as the file says are let through, so that something is made already when the others wait.
                if [ -e /work/hold ] && [ "$(/usr/bin/wc -l < /work/pieces.log)" -gt "$(cat /work/hold)" ]; then
                    echo held >> /work/held.log
                    while [ -e /work/hold ]; do /usr/bin/sleep 0.1; done
                fi
                # What isn't the file's fault, each for a film of its own size. 1: the disk is full, as ffmpeg's HLS writer
                # takes it: the file ends early, and it says nothing and exits with 0.
                if [ -e /work/trouble ]; then
                    case "$*" in
                    *scale=300:168*) trap '' XFSZ; ulimit -f 8 ;;
                    *scale=256:144*) echo "Error closing file: No space left on device" >&2; exit 228 ;;
                    esac
                fi
                # Killed by somebody else: one size at its first two tries, and one every time.
                case "$*" in
                *scale=192:108*) [ "$(/usr/bin/grep -c 'scale=192:108' /work/pieces.log)" -le 2 ] && kill -9 $$ ;;
                *scale=160:90*) kill -9 $$ ;;
                # A single picture that takes ffmpeg much longer than the CPU time it has: it can't stop when it is told to.
                *scale=288:162*) exec /usr/bin/prlimit --cpu=1:6 /usr/bin/ffmpeg -nostdin -loglevel error -filter_threads 1 \
                    -f lavfi -i testsrc2=s=1920x1080 -vf nlmeans=r=99 -frames:v 2 -f null - ;;
                esac
                if [ -e /work/write-too-much ]; then /usr/bin/head -c 30000000 /dev/zero > /work/too-much; exit $?; fi
                ;;
            esac
            exec /usr/bin/ffmpeg "$@"
            """;

    private final GenericContainer<?> container;

    ServiceContainer(FakePostService post) {
        Testcontainers.exposeHostPorts(post.port());
        var image = new ImageFromDockerfile("halfstop-processing-test", false)
                .withFileFromPath("Dockerfile", Path.of("Dockerfile"))
                .withFileFromPath("build/libs/processing-service.jar", Path.of("build/libs/processing-service.jar"));
        var settings = Compose.environment("processing-service");
        settings.putAll(Map.of("POST_URL", "http://host.testcontainers.internal:" + post.port(),
                "FFMPEG", "/tools/ffmpeg", "MANAGEMENT_TRACING_EXPORT_ENABLED", "false"));
        container = new GenericContainer<>(image).withNetwork(Infra.NETWORK).withNetworkAliases("processing-service")
                .withEnv(settings).withExposedPorts(API, MANAGEMENT)
                .withFileSystemBind(tools().toString(), "/tools", BindMode.READ_ONLY)
                .withTmpFs(Map.of("/tmp", "size=64m"))
                .withCreateContainerCmdModifier(c -> {
                    c.withVolumes(new Volume("/work"));
                    c.getHostConfig().withReadonlyRootfs(Compose.<Boolean>get("processing-service", "read_only"))
                            .withCapDrop(Compose.<List<String>>get("processing-service", "cap_drop").stream()
                                    .map(Capability::valueOf).toArray(Capability[]::new))
                            .withSecurityOpts(Compose.get("processing-service", "security_opt"))
                            .withMemory(Compose.memory("processing-service"))
                            .withNanoCPUs(Compose.nanoCpus("processing-service"))
                            .withPidsLimit(Compose.<Integer>get("processing-service", "pids_limit").longValue());
                })
                .waitingFor(Wait.forHttp("/actuator/health/readiness").forPort(MANAGEMENT)
                        .withStartupTimeout(Duration.ofMinutes(3)));
    }

    private static Path tools() {
        try {
            var folder = Files.createDirectories(Path.of("build/tools").toAbsolutePath());
            Files.setPosixFilePermissions(Files.writeString(folder.resolve("ffmpeg"), SCRIPT),
                    PosixFilePermissions.fromString("rwxr-xr-x"));
            return folder;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    void start() {
        container.start();
    }

    void stop() {
        container.stop();
    }

    /** SIGKILL: no shutdown hook, no goodbye. */
    void kill() {
        container.getDockerClient().killContainerCmd(container.getContainerId()).exec();
        Awaitility.await().until(() -> !container.isRunning());
    }

    void startAgain() {
        container.getDockerClient().startContainerCmd(container.getContainerId()).exec();
        Awaitility.await().atMost(Duration.ofMinutes(2)).ignoreExceptions().until(() -> RestClient.create(
                        "http://127.0.0.1:" + port(MANAGEMENT)).get().uri("/actuator/health/readiness").retrieve()
                .toBodilessEntity().getStatusCode().is2xxSuccessful());
    }

    /** Docker gives it another one at every start. */
    private int port(int inside) {
        var bindings = container.getDockerClient().inspectContainerCmd(container.getContainerId()).exec().getNetworkSettings()
                .getPorts().getBindings();
        return bindings.entrySet().stream().filter(e -> e.getKey().getPort() == inside)
                .map(e -> Integer.parseInt(e.getValue()[0].getHostPortSpec())).findFirst().orElseThrow();
    }

    String steps(UUID draftId) {
        return RestClient.create("http://127.0.0.1:" + port(API)).get().uri("/api/drafts/{id}/steps", draftId)
                .header("X-Caller-Token", Compose.secret("GATEWAY_TO_PROCESSING_TOKEN")).header("X-User-Id", "ben")
                .retrieve().body(String.class);
    }

    String run(String command) {
        try {
            var result = container.execInContainer("sh", "-c", command);
            return (result.getStdout() + result.getStderr()).strip();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    /** {@code 720p/00003} for each time ffmpeg was started on a piece of this video; a video is known by its size here. */
    List<String> piecesStarted() {
        return run("cat /work/pieces.log 2>/dev/null").lines().map(l -> l.replaceAll(".*scale=(\\d+:\\d+).*-start_number (\\d+).*", "$1 $2"))
                .collect(Collectors.toList());
    }

    String log() {
        return container.getLogs();
    }
}
