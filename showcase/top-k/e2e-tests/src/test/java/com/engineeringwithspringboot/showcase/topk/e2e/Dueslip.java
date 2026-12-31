package com.engineeringwithspringboot.showcase.topk.e2e;

import com.engineeringwithspringboot.showcase.topk.desks.DesksApplication;
import com.engineeringwithspringboot.showcase.topk.gateway.GatewayApplication;
import com.engineeringwithspringboot.showcase.topk.loancounter.LoanCounterApplication;
import com.engineeringwithspringboot.showcase.topk.loaningest.LoanIngestApplication;
import com.engineeringwithspringboot.showcase.topk.toptitles.TopTitlesApplication;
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
final class Dueslip implements AutoCloseable {

    /** What passes are signed with. */
    static final String PASS_KEY = "e2e-key-of-the-passes-of-all-desks";

    /** In the order they start; the names are those of compose.yaml's variables. */
    enum Service {
        INGEST(LoanIngestApplication.class, LoanIngestApplication.CONFIG_NAME),
        COUNTER(LoanCounterApplication.class, LoanCounterApplication.CONFIG_NAME),
        TITLES(TopTitlesApplication.class, TopTitlesApplication.CONFIG_NAME),
        GATEWAY(GatewayApplication.class, GatewayApplication.CONFIG_NAME),
        DESKS(DesksApplication.class, DesksApplication.CONFIG_NAME);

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
    private final Infra infra = new Infra();

    Dueslip start() {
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
        for (var callee : List.of(Service.INGEST, Service.TITLES, Service.DESKS)) {
            env.put("GATEWAY_TO_" + callee + "_TOKEN", "e2e-token-of-the-gateway-for-" + callee);
        }
        for (var callee : Service.values()) {
            env.put(callee + "_URL", url(callee));
            env.put(callee + "_HEALTH_URL", "http://127.0.0.1:" + managementPorts.get(callee));
        }
        env.put("DUESLIP_URL", url());
        env.put("DESK_PASS_KEY", PASS_KEY);
        env.put("OPENING_FIGURES", Path.of("../contracts/data/opening.csv").toAbsolutePath().normalize().toString());
        env.put("DESKS_RETRY_FIRST", "2s");
        env.put("DESKS_RETRY_MOST", "10s");
        env.put("DEMO", "true");
        env.put("COUNTING_ROOM", "true");
        env.put("PORT", String.valueOf(ports.get(service)));
        env.put("MANAGEMENT_PORT", String.valueOf(managementPorts.get(service)));
        env.put("server.address", "127.0.0.1");
        env.put("management.server.address", "127.0.0.1");
        env.put("management.tracing.export.enabled", "false");
        env.put("LOG_FORMAT", "");
        env.put("spring.autoconfigure.exclude", notItsOwn(service));
        return env;
    }

    /**
     * One classpath for all: each service would find the others' Postgres, Kafka and routing on it. In their own jars they
     * don't, so that auto-configuration is left out. loan-counter makes its four pools itself.
     */
    private static String notItsOwn(Service service) {
        var foreign = new ArrayList<>(List.of("org.springframework.boot.data.redis."));
        if (service != Service.DESKS) {
            foreign.addAll(List.of("org.springframework.boot.jdbc.", "org.springframework.boot.flyway."));
        }
        if (service == Service.GATEWAY || service == Service.DESKS) {
            foreign.add("org.springframework.boot.kafka.");
        }
        if (service != Service.GATEWAY) {
            foreign.add("org.springframework.cloud.");
        }
        return ImportCandidates.load(AutoConfiguration.class, Dueslip.class.getClassLoader()).getCandidates().stream()
                .filter(name -> foreign.stream().anyMatch(name::startsWith)).collect(Collectors.joining(","));
    }

    /** Held until its service starts: the containers take a while, and a free port doesn't stay free that long. */
    private int reserve() {
        try {
            var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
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
