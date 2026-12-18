package com.engineeringwithspringboot.showcase.youtube.e2e;

import com.engineeringwithspringboot.showcase.youtube.gateway.GatewayApplication;
import com.engineeringwithspringboot.showcase.youtube.processing.ProcessingApplication;
import com.engineeringwithspringboot.showcase.youtube.video.VideoApplication;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * The whole app in this JVM: compose's infrastructure in Testcontainers ({@link Infra}), and each service its own Spring
 * context with its own config file, on its own ports, configured through the variables compose.yaml sets.
 */
final class Benchreel implements AutoCloseable {

    enum Service {
        VIDEO(VideoApplication.class, "video-service"),
        PROCESSING(ProcessingApplication.class, "processing-service"),
        GATEWAY(GatewayApplication.class, "gateway");

        final Class<?> main;
        final String config;

        Service(Class<?> main, String config) {
            this.main = main;
            this.config = config;
        }
    }

    private final Map<Service, Integer> ports = new EnumMap<>(Service.class);
    private final Map<Service, Integer> managementPorts = new EnumMap<>(Service.class);
    private final Map<Integer, ServerSocket> reserved = new HashMap<>();
    private final List<ConfigurableApplicationContext> running = new ArrayList<>();
    private Infra infra;

    Benchreel start() {
        for (var service : Service.values()) {
            ports.put(service, reserve());
            managementPorts.put(service, reserve());
        }
        infra = new Infra(ports.get(Service.PROCESSING)).start();
        for (var service : Service.values()) {
            release(ports.get(service));
            release(managementPorts.get(service));
            running.add(new SpringApplicationBuilder(service.main)
                    .properties("spring.config.name=" + service.config)
                    .run(environment(service).entrySet().stream().map(e -> "--" + e.getKey() + "=" + e.getValue())
                            .toArray(String[]::new)));
        }
        return this;
    }

    /** The one address people know, besides the two it hands them: the upload door and the edge. */
    String url() {
        return url(Service.GATEWAY);
    }

    private String url(Service service) {
        return "http://127.0.0.1:" + ports.get(service);
    }

    private String healthUrl(Service service) {
        return "http://127.0.0.1:" + managementPorts.get(service);
    }

    private Map<String, String> environment(Service service) {
        var env = new HashMap<String, String>(infra.environment());
        for (var link : List.of("GATEWAY_TO_VIDEO", "GATEWAY_TO_PROCESSING", "PROCESSING_TO_VIDEO")) {
            env.put(link + "_TOKEN", "e2e-" + link.toLowerCase());
        }
        env.put("PORT", String.valueOf(ports.get(service)));
        env.put("MANAGEMENT_PORT", String.valueOf(managementPorts.get(service)));
        env.put("server.address", "127.0.0.1");
        env.put("management.tracing.export.enabled", "false");
        env.put("LOG_FORMAT", "");
        env.put("spring.autoconfigure.exclude", notItsOwn(service));
        env.put("VIDEO_URL", url(Service.VIDEO));
        env.put("VIDEO_HEALTH_URL", healthUrl(Service.VIDEO));
        env.put("PROCESSING_URL", url(Service.PROCESSING));
        env.put("PROCESSING_HEALTH_URL", healthUrl(Service.PROCESSING));
        env.put("DEMO_PEOPLE", "true");
        env.put("MAX_FILE_SIZE", "500MB");
        env.put("MAX_CLIP_LENGTH", "10m");
        env.put("RETRY_PAUSE_MAX", "30s");
        env.put("WORK_DIR", Path.of("build", "e2e", "work").toAbsolutePath().toString());
        env.putAll(Media.tools());
        return env;
    }

    /**
     * One classpath for all: the gateway and processing-service would find video-service's database and Redis on it, and the
     * services the gateway's routing. In their own jars they don't, so that auto-configuration is left out.
     */
    private static String notItsOwn(Service service) {
        var stores = List.of("org.springframework.boot.jdbc.", "org.springframework.boot.flyway.",
                "org.springframework.boot.data.redis.");
        var foreign = new ArrayList<String>();
        if (service != Service.VIDEO) {
            foreign.addAll(stores);
        }
        if (service != Service.GATEWAY) {
            foreign.add("org.springframework.cloud.");
        }
        return ImportCandidates.load(AutoConfiguration.class, Benchreel.class.getClassLoader()).getCandidates().stream()
                .filter(name -> foreign.stream().anyMatch(name::startsWith)).collect(Collectors.joining(","));
    }

    /** Held until its service starts: the containers take a while, and a free port doesn't stay free that long. */
    private int reserve() {
        try {
            var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
            reserved.put(socket.getLocalPort(), socket);
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void release(int port) {
        try {
            reserved.remove(port).close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void close() {
        running.reversed().forEach(ConfigurableApplicationContext::close);
        if (infra != null) {
            infra.close();
        }
    }
}
