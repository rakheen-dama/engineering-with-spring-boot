package com.engineeringwithspringboot.jobscheduler.systemtests.support;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * The whole design in this JVM: every instance its own Spring context, on its own port, with its service's config file
 * ({@code spring.config.name}) and tables; the queues are this system's own too. Ports are reserved before anything
 * starts. Options are the services' configuration properties; test seams are beans handed to one instance or to all of
 * a service. An instance can be stopped and started again (on the same port) mid-test.
 */
public final class SystemUnderTest implements AutoCloseable {

    private static final AtomicInteger SYSTEMS = new AtomicInteger();
    private static final List<String> RUN_QUEUES = List.of("runs-fast", "runs-slow", "runs-dead");

    public static final class Builder {

        private final Map<Service, Map<String, String>> properties = new EnumMap<>(Service.class);
        private final Map<Node, List<Object>> beans = new EnumMap<>(Node.class);
        private Set<Node> nodes = EnumSet.of(Node.OUTSIDE, Node.WORKER, Node.SCHEDULE, Node.GATEWAY);

        private Builder() {
        }

        /** Instead of one instance of everything. Without a worker, the queues are there but nobody reads them. */
        public Builder nodes(Node... nodes) {
            this.nodes = EnumSet.copyOf(List.of(nodes));
            return this;
        }

        public Builder set(Service service, String key, Object value) {
            properties.computeIfAbsent(service, s -> new LinkedHashMap<>()).put(key, String.valueOf(value));
            return this;
        }

        public Builder bean(Node node, Object bean) {
            beans.computeIfAbsent(node, s -> new ArrayList<>()).add(bean);
            return this;
        }

        public Builder bean(Service service, Object bean) {
            for (var node : Node.values()) {
                if (node.service == service) {
                    bean(node, bean);
                }
            }
            return this;
        }

        public SystemUnderTest start() {
            for (int attempt = 1; ; attempt++) {
                var system = new SystemUnderTest(this);
                try {
                    if (nodes.stream().noneMatch(node -> node.service == Service.WORKER)) {
                        RUN_QUEUES.forEach(queue -> Queue.create(system.queue(queue)));
                    }
                    nodes.forEach(system::start);
                    return system;
                } catch (RuntimeException e) {
                    system.close();
                    if (attempt == 3 || !portTaken(e)) {
                        throw e;
                    }
                }
            }
        }

        private static boolean portTaken(Throwable e) {
            for (var t = e; t != null; t = t.getCause()) {
                if (t instanceof java.net.BindException || t.getClass().getSimpleName().equals("PortInUseException")) {
                    return true;
                }
            }
            return false;
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    private final int id = SYSTEMS.incrementAndGet();
    private final Builder options;
    private final Map<Node, ConfigurableApplicationContext> running = new EnumMap<>(Node.class);
    private final Map<Node, Integer> ports = new EnumMap<>(Node.class);

    private SystemUnderTest(Builder options) {
        this.options = options;
        for (var node : Node.values()) {
            ports.put(node, freePort());
        }
    }

    /** Every instance listens on 127.0.0.1 only and is called there (another process could answer on "localhost"). */
    public URI uri(Node node) {
        return URI.create("http://127.0.0.1:" + ports.get(node));
    }

    /** Where users go: the gateway, or in a small system schedule-service itself. */
    URI entry() {
        return uri(running.containsKey(Node.GATEWAY) ? Node.GATEWAY : Node.SCHEDULE);
    }

    public <T> T bean(Node node, Class<T> type) {
        return running.get(node).getBean(type);
    }

    public String queue(String name) {
        return name + "-s" + id;
    }

    /** The access key, and so the set of tables, of one service in this system. */
    public String accessKey(Service service) {
        return service.name().toLowerCase() + "s" + id;
    }

    public void start(Node node) {
        var args = new ArrayList<String>();
        properties(node).forEach((k, v) -> args.add("--" + k + "=" + v));
        var beans = options.beans.getOrDefault(node, List.of());
        var context = new SpringApplicationBuilder(node.service.main)
                .properties("spring.config.name=" + node.service.configName)
                .initializers(ctx -> {
                    for (int i = 0; i < beans.size(); i++) {
                        ctx.getBeanFactory().registerSingleton("testSeam" + i, beans.get(i));
                    }
                })
                .run(args.toArray(String[]::new));
        running.put(node, context);
    }

    /** Stops one instance (its port stays reserved for {@link #start}). */
    public void stop(Node node) {
        var context = running.remove(node);
        if (context != null) {
            context.close();
        }
    }

    @Override
    public void close() {
        // All at once: each waits for its long polls.
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            running.values().forEach(context -> threads.submit(context::close));
        }
        running.clear();
    }

    private Map<String, String> properties(Node node) {
        var p = new LinkedHashMap<String, String>();
        p.put("server.port", String.valueOf(ports.get(node)));
        p.put("server.address", "127.0.0.1");
        p.put("server.shutdown", "immediate");
        p.put("management.tracing.export.enabled", "false");
        p.put("management.otlp.metrics.export.enabled", "false");
        if (node.service != Service.GATEWAY) {
            p.put("spring.cloud.gateway.server.webmvc.form-filter.enabled", "false");     // a shared classpath
        }
        switch (node.service) {
            case SCHEDULE -> {
                aws(p, node.service);
                for (var queue : List.of("fast", "slow", "dead")) {
                    p.put("schedule.queues." + queue, queue("runs-" + queue));
                }
                p.put("schedule.queues.outcomes", queue("outcomes"));
                p.put("schedule.long-poll", "1s");
                p.put("schedule.shards", "4");
            }
            case WORKER -> {
                aws(p, node.service);
                for (var queue : List.of("fast", "slow", "dead")) {
                    p.put("worker.names." + queue, queue("runs-" + queue));
                }
                p.put("worker.names.outcomes", queue("outcomes"));
                p.put("worker.long-poll", "1s");
                p.put("worker.outside", uri(Node.OUTSIDE).toString());
            }
            case GATEWAY -> {
                p.put("gateway.services.schedule", uri(Node.SCHEDULE).toString());
                p.put("spring.http.clients.read-timeout", "15s");
            }
            case OUTSIDE -> { }
        }
        p.putAll(options.properties.getOrDefault(node.service, Map.of()));
        return p;
    }

    private void aws(Map<String, String> p, Service service) {
        p.put("aws.dynamodb", Infra.dynamoDb().toString());
        p.put("aws.sqs", Infra.sqs().toString());
        p.put("aws.access-key", accessKey(service));
    }

    private static int freePort() {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
