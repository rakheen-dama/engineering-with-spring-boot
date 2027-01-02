package com.engineeringwithspringboot.showcase.instagram.e2e;

import com.engineeringwithspringboot.showcase.instagram.feed.FeedApplication;
import com.engineeringwithspringboot.showcase.instagram.follow.FollowApplication;
import com.engineeringwithspringboot.showcase.instagram.gateway.GatewayApplication;
import com.engineeringwithspringboot.showcase.instagram.post.PostApplication;
import com.engineeringwithspringboot.showcase.instagram.processing.ProcessingApplication;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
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
 * The whole app in this JVM: compose's infrastructure in Testcontainers ({@link Infra}), and each of its six containers a Spring
 * context of its own with its own config file, on its own ports, configured through the variables compose.yaml sets.
 */
final class Halfstop implements AutoCloseable {

    /** compose.yaml's containers, in the order they start here; any other would do. */
    enum Part {
        FEED_API(FeedApplication.class, FeedApplication.CONFIG_NAME),
        FEED_WORKER(FeedApplication.class, FeedApplication.CONFIG_NAME),
        FOLLOW(FollowApplication.class, FollowApplication.CONFIG_NAME),
        POST(PostApplication.class, PostApplication.CONFIG_NAME),
        PROCESSING(ProcessingApplication.class, ProcessingApplication.CONFIG_NAME),
        GATEWAY(GatewayApplication.class, GatewayApplication.CONFIG_NAME);

        final Class<?> main;
        final String config;

        Part(Class<?> main, String config) {
            this.main = main;
            this.config = config;
        }
    }

    private static final List<String> CALLS = List.of("GATEWAY_TO_POST", "GATEWAY_TO_FOLLOW", "GATEWAY_TO_FEED", "GATEWAY_TO_PROCESSING",
            "FEED_TO_POST", "FEED_TO_FOLLOW", "PROCESSING_TO_POST");

    private final Map<Part, Integer> ports = new EnumMap<>(Part.class);
    private final Map<Part, Integer> managementPorts = new EnumMap<>(Part.class);
    private final Map<Integer, ServerSocket> reserved = new HashMap<>();
    private final List<ConfigurableApplicationContext> running = new ArrayList<>();
    private Infra infra;

    Halfstop start() {
        try {
            for (var part : Part.values()) {
                ports.put(part, reserve());
                managementPorts.put(part, reserve());
            }
            infra = new Infra(ports.get(Part.PROCESSING));
            infra.start();
            for (var part : Part.values()) {
                release(ports.get(part));
                release(managementPorts.get(part));
                running.add(new SpringApplicationBuilder(part.main)
                        .properties("spring.config.name=" + part.config)
                        .run(environment(part).entrySet().stream().map(e -> "--" + e.getKey() + "=" + e.getValue())
                                .toArray(String[]::new)));
            }
            return this;
        } catch (RuntimeException e) {
            close();
            throw e;
        }
    }

    /** The one address people know, besides the two it hands them: the upload door and the edge. */
    String url() {
        return url(Part.GATEWAY);
    }

    private String url(Part part) {
        return "http://127.0.0.1:" + ports.get(part);
    }

    private String healthUrl(Part part) {
        return "http://127.0.0.1:" + managementPorts.get(part);
    }

    private Map<String, String> environment(Part part) {
        var env = new HashMap<>(infra.environment());
        CALLS.forEach(call -> env.put(call + "_TOKEN", "e2e-token-" + call));
        for (var callee : List.of(Part.POST, Part.FOLLOW, Part.PROCESSING)) {
            env.put(callee + "_URL", url(callee));
            env.put(callee + "_HEALTH_URL", healthUrl(callee));
        }
        env.put("FEED_URL", url(Part.FEED_API));
        env.put("FEED_HEALTH_URL", healthUrl(Part.FEED_API));
        env.put("FEED_WORKER_HEALTH_URL", healthUrl(Part.FEED_WORKER));
        env.put("FEED_ROLES", part == Part.FEED_WORKER ? "worker" : "api");
        env.put("PORT", String.valueOf(ports.get(part)));
        env.put("MANAGEMENT_PORT", String.valueOf(managementPorts.get(part)));
        env.put("server.address", "127.0.0.1");
        env.put("management.tracing.export.enabled", "false");
        env.put("LOG_FORMAT", "");
        env.put("DEMO_PEOPLE", "true");
        env.put("POPULAR_FROM", "50");
        env.put("MAX_PHOTO_SIZE", "8MB");
        env.put("MAX_VIDEO_SIZE", "200MB");
        env.put("MAX_VIDEO_LENGTH", "90s");
        env.put("RETRY_PAUSE_MAX", "30s");
        if (part != Part.GATEWAY) {
            env.put("spring.autoconfigure.exclude", theGateways());
        }
        return env;
    }

    /** One classpath for all: each service would find the gateway's routing on it. In their own jars they don't. */
    private static String theGateways() {
        return ImportCandidates.load(AutoConfiguration.class, Halfstop.class.getClassLoader()).getCandidates().stream()
                .filter(name -> name.startsWith("org.springframework.cloud.")).collect(Collectors.joining(","));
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
        List.copyOf(reserved.keySet()).forEach(this::release);
        if (infra != null) {
            infra.close();
        }
    }
}
