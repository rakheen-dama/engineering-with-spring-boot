package com.engineeringwithspringboot.showcase.instagram.processing.support;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.startupcheck.OneShotStartupCheckStrategy;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * Temporal and storage as compose.yaml has them, storage prepared by the app's own setup.sh, so the keys open their prefixes
 * and nothing else. Each is started once, by the first test that needs it.
 */
public final class Infra {

    /** A namespace of its own, for tests that bring their own workers. */
    public static final String FAKES = "fakes";
    public static final String TRACES = "traces";

    public static final Network NETWORK = Network.newNetwork();

    private Infra() {
    }

    private static final class Temporal {

        private static final GenericContainer<?> SERVER = service("temporal").withExposedPorts(7233).withCommand(command())
                .waitingFor(Wait.forSuccessfulCommand("temporal operator namespace describe " + FAKES + " --address localhost:7233")
                        .withStartupTimeout(Duration.ofMinutes(2)));

        static {
            SERVER.start();
        }

        private static String[] command() {
            List<String> command = new ArrayList<>(Compose.command("temporal"));
            command.addAll(List.of("--namespace", TRACES, "--namespace", FAKES));
            return command.toArray(String[]::new);
        }
    }

    private static final class Storage {

        private static final GenericContainer<?> RELAY = service("storage-events")
                .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../storage-events/nginx.conf.template")),
                        "/etc/nginx/templates/default.conf.template")
                .withExposedPorts(8080);
        private static final GenericContainer<?> SERVER = service("rustfs").withExposedPorts(9000)
                .waitingFor(Wait.forHttp("/health/ready").forPort(9000).withStartupTimeout(Duration.ofMinutes(2)));

        static {
            RELAY.start();                    // storage looks for it once, when it starts
            SERVER.start();
            service("storage-setup")
                    .withCreateContainerCmdModifier(c -> c.withEntrypoint("/bin/sh", "/setup.sh"))
                    .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../storage-setup/setup.sh")), "/setup.sh")
                    .withStartupCheckStrategy(new OneShotStartupCheckStrategy().withTimeout(Duration.ofMinutes(1)))
                    .start();
        }
    }

    private static GenericContainer<?> service(String name) {
        return new GenericContainer<>(Compose.image(name)).withNetwork(NETWORK).withNetworkAliases(name)
                .withEnv(Compose.environmentOrNone(name))
                .withCreateContainerCmdModifier(c -> c.getHostConfig()
                        .withMemory(Compose.memory(name)).withNanoCPUs(Compose.nanoCpus(name)));
    }

    public static int temporalPort() {
        return Temporal.SERVER.getMappedPort(7233);
    }

    public static String temporalAddress() {
        return "127.0.0.1:" + temporalPort();
    }

    public static int storagePort() {
        return Storage.SERVER.getMappedPort(9000);
    }

    /** Storage as one of its users. */
    public static S3Client storageAs(String user, String secretVariable) {
        return S3Client.builder().endpointOverride(URI.create("http://127.0.0.1:" + storagePort())).region(Region.US_EAST_1)
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(user, Compose.secret(secretVariable))))
                .forcePathStyle(true).build();
    }
}
