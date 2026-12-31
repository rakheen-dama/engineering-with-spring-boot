package com.engineeringwithspringboot.showcase.uber.e2e;

import com.engineeringwithspringboot.showcase.uber.city.CityApplication;
import com.engineeringwithspringboot.showcase.uber.gateway.GatewayApplication;
import com.engineeringwithspringboot.showcase.uber.location.LocationApplication;
import com.engineeringwithspringboot.showcase.uber.matching.MatchingApplication;
import com.engineeringwithspringboot.showcase.uber.ride.RideApplication;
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
 * The whole app in this JVM: compose's infrastructure in Testcontainers ({@link Infra}), and each service its own Spring
 * context with its own config file, on its own ports, configured through the variables compose.yaml sets.
 */
final class Kerbline implements AutoCloseable {

    /** In the order they start. */
    enum Service {
        RIDE(RideApplication.class, RideApplication.CONFIG_NAME),
        LOCATION(LocationApplication.class, LocationApplication.CONFIG_NAME),
        MATCHING(MatchingApplication.class, MatchingApplication.CONFIG_NAME),
        GATEWAY(GatewayApplication.class, GatewayApplication.CONFIG_NAME),
        CITY(CityApplication.class, CityApplication.CONFIG_NAME);

        final Class<?> main;
        final String config;

        Service(Class<?> main, String config) {
            this.main = main;
            this.config = config;
        }
    }

    /** contracts/README.md, "Caller tokens". */
    private static final List<String> CALLS = List.of("GATEWAY_TO_RIDE", "GATEWAY_TO_LOCATION", "GATEWAY_TO_CITY", "RIDE_TO_LOCATION",
            "RIDE_TO_CITY", "MATCHING_TO_RIDE", "MATCHING_TO_LOCATION", "MATCHING_TO_CITY");

    private final Map<Service, Integer> ports = new EnumMap<>(Service.class);
    private final Map<Service, Integer> managementPorts = new EnumMap<>(Service.class);
    private final Map<Integer, ServerSocket> reserved = new HashMap<>();
    private final List<ConfigurableApplicationContext> running = new ArrayList<>();
    private final Infra infra = new Infra();

    Kerbline start() {
        try {
            for (var service : Service.values()) {
                ports.put(service, reserve());
                managementPorts.put(service, reserve());
            }
            infra.start();
            for (var service : Service.values()) {
                release(ports.get(service));
                release(managementPorts.get(service));
                running.add(new SpringApplicationBuilder(service.main)
                        .properties("spring.config.name=" + service.config)
                        .run(environment(service).entrySet().stream().map(e -> "--" + e.getKey() + "=" + e.getValue())
                                .toArray(String[]::new)));
            }
            return this;
        } catch (RuntimeException e) {
            close();
            throw e;
        }
    }

    /** The one address people know. */
    String url() {
        return url(Service.GATEWAY);
    }

    private String url(Service service) {
        return "http://127.0.0.1:" + ports.get(service);
    }

    private Map<String, String> environment(Service service) {
        var env = new HashMap<>(infra.environment());
        CALLS.forEach(call -> env.put(call + "_TOKEN", "e2e-token-" + call));
        for (var callee : Service.values()) {
            env.put(callee + "_URL", url(callee));
            env.put(callee + "_HEALTH_URL", "http://127.0.0.1:" + managementPorts.get(callee));
        }
        env.put("KERBLINE_URL", url());
        env.put("PORT", String.valueOf(ports.get(service)));
        env.put("MANAGEMENT_PORT", String.valueOf(managementPorts.get(service)));
        env.put("server.address", "127.0.0.1");
        env.put("management.tracing.export.enabled", "false");
        env.put("LOG_FORMAT", "");
        env.put("spring.autoconfigure.exclude", notItsOwn(service));
        env.put("DEMO", "true");
        return env;
    }

    /**
     * One classpath for all: each service would find the others' Postgres, Kafka and routing on it. In their own jars they
     * don't, so that auto-configuration is left out.
     */
    private static String notItsOwn(Service service) {
        var foreign = new ArrayList<>(List.of("org.springframework.boot.data.redis."));
        if (service != Service.RIDE) {
            foreign.addAll(List.of("org.springframework.boot.jdbc.", "org.springframework.boot.flyway."));
        }
        if (service == Service.GATEWAY || service == Service.CITY) {
            foreign.add("org.springframework.boot.kafka.");
        }
        if (service != Service.GATEWAY) {
            foreign.add("org.springframework.cloud.");
        }
        return ImportCandidates.load(AutoConfiguration.class, Kerbline.class.getClassLoader()).getCandidates().stream()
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
        infra.close();
    }
}
