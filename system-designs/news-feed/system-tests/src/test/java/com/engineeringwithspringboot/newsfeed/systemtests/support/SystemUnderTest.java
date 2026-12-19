package com.engineeringwithspringboot.newsfeed.systemtests.support;


import com.engineeringwithspringboot.newsfeed.feed.aws.DynamoMeter;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * The whole design in this JVM: every service its own Spring context, on its own port, with its own config file
 * ({@code spring.config.name}) and its own tables; queues and cache keys are this system's own too. Ports are reserved
 * before anything starts. Options are the services' configuration properties; test seams are beans handed to one
 * service. A service can be stopped and started again (on the same port) mid-test.
 */
public final class SystemUnderTest implements AutoCloseable {

    private static final AtomicInteger SYSTEMS = new AtomicInteger();

    public static final class Builder {

        private final Map<Service, Map<String, String>> properties = new EnumMap<>(Service.class);
        private final Map<Service, List<Object>> beans = new EnumMap<>(Service.class);

        private Service freezable;

        private Builder() {
        }

        /** feed-service reaches this one through a proxy that {@link SystemUnderTest#freeze} can stop. */
        public Builder freezable(Service service) {
            this.freezable = service;
            return this;
        }

        public Builder set(Service service, String key, Object value) {
            properties.computeIfAbsent(service, s -> new LinkedHashMap<>()).put(key, String.valueOf(value));
            return this;
        }

        public Builder bean(Service service, Object bean) {
            beans.computeIfAbsent(service, s -> new ArrayList<>()).add(bean);
            return this;
        }

        public SystemUnderTest start() {
            for (int attempt = 1; ; attempt++) {
                var system = new SystemUnderTest(this);
                try {
                    for (var service : Service.values()) {
                        system.start(service);
                    }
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
    private final Map<Service, ConfigurableApplicationContext> running = new EnumMap<>(Service.class);
    private final Map<Service, Integer> ports = new EnumMap<>(Service.class);

    private final FreezableProxy proxy;

    private SystemUnderTest(Builder options) {
        this.options = options;
        for (var service : Service.values()) {
            ports.put(service, freePort());
        }
        this.proxy = options.freezable == null ? null : new FreezableProxy(ports.get(options.freezable));
    }

    /** Every service listens on 127.0.0.1 only and is called there (another process could answer on "localhost"). */
    public URI uri(Service service) {
        return URI.create("http://127.0.0.1:" + ports.get(service));
    }

    /** The service takes connections and answers nothing, as if its machine hung. */
    public void freeze() {
        proxy.frozen(true);
    }

    public void thaw() {
        proxy.frozen(false);
    }

    private String asFeedSeesIt(Service service) {
        return service == options.freezable ? "http://127.0.0.1:" + proxy.port() : uri(service).toString();
    }

    public <T> T bean(Service service, Class<T> type) {
        return running.get(service).getBean(type);
    }

    public String queue(String name) {
        return name + "-s" + id;
    }

    /** The access key, and so the set of tables, of one service in this system. */
    public String accessKey(Service service) {
        return service.name().toLowerCase() + "s" + id;
    }

    public String cachePrefix() {
        return "post:s" + id + ":";
    }

    /** What feed-service's DynamoDB requests cost so far; {@code prefix}: an operation and a table, or the start of it. */
    public DynamoMeter.Cost feedCost(String prefix) {
        return bean(Service.FEED, DynamoMeter.class).cost(prefix);
    }

    /** Write units spent on feeds so far, whichever way they are stored: a small entry is one. */
    public double feedWriteUnits() {
        return feedCost("BatchWriteItem feed-").units() + feedCost("UpdateItem feed-").units();
    }

    /** Read units so far, of all services. */
    public double readUnits() {
        double units = 0;
        for (var operation : List.of("GetItem", "BatchGetItem", "Query")) {
            units += feedCost(operation).units()
                    + bean(Service.POSTS, com.engineeringwithspringboot.newsfeed.posts.aws.DynamoMeter.class)
                            .cost(operation).units()
                    + bean(Service.FOLLOWS, com.engineeringwithspringboot.newsfeed.follows.aws.DynamoMeter.class)
                            .cost(operation).units();
        }
        return units;
    }

    /** Requests to DynamoDB so far, of all services. */
    public Map<String, Long> requests() {
        var requests = new TreeMap<String, Long>();
        bean(Service.FEED, DynamoMeter.class).costs().forEach((k, c) -> requests.merge(k, c.requests(), Long::sum));
        bean(Service.POSTS, com.engineeringwithspringboot.newsfeed.posts.aws.DynamoMeter.class).costs()
                .forEach((k, c) -> requests.merge(k, c.requests(), Long::sum));
        bean(Service.FOLLOWS, com.engineeringwithspringboot.newsfeed.follows.aws.DynamoMeter.class).costs()
                .forEach((k, c) -> requests.merge(k, c.requests(), Long::sum));
        return requests;
    }

    /** What was requested since {@code before}, without the stream relays' bookkeeping. */
    public Map<String, Long> requestsSince(Map<String, Long> before) {
        return requests().entrySet().stream().filter(e -> !e.getKey().endsWith("stream-positions"))
                .filter(e -> e.getValue() > before.getOrDefault(e.getKey(), 0L))
                .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue() - before.getOrDefault(e.getKey(), 0L),
                        (a, b) -> a, TreeMap::new));
    }

    public void start(Service service) {
        var args = new ArrayList<String>();
        properties(service).forEach((k, v) -> args.add("--" + k + "=" + v));
        var beans = options.beans.getOrDefault(service, List.of());
        var context = new SpringApplicationBuilder(service.main)
                .properties("spring.config.name=" + service.configName)
                .initializers(ctx -> {
                    for (int i = 0; i < beans.size(); i++) {
                        ctx.getBeanFactory().registerSingleton("testSeam" + i, beans.get(i));
                    }
                })
                .run(args.toArray(String[]::new));
        running.put(service, context);
    }

    /** Stops one service, as a crash or a deploy would (its port stays reserved for {@link #start}). */
    public void stop(Service service) {
        var context = running.remove(service);
        if (context != null) {
            context.close();
        }
    }

    @Override
    public void close() {
        var services = new ArrayList<>(running.keySet());
        for (int i = services.size() - 1; i >= 0; i--) {
            stop(services.get(i));
        }
        if (proxy != null) {
            proxy.close();
        }
    }

    private Map<String, String> properties(Service service) {
        var p = new LinkedHashMap<String, String>();
        p.put("server.port", String.valueOf(ports.get(service)));
        p.put("server.address", "127.0.0.1");
        p.put("management.tracing.export.enabled", "false");
        p.put("management.otlp.metrics.export.enabled", "false");
        if (service != Service.GATEWAY) {
            p.put("spring.cloud.gateway.server.webmvc.form-filter.enabled", "false");     // a shared classpath
            p.put("aws.dynamodb", Infra.dynamoDb().toString());
            p.put("aws.sqs", Infra.sqs().toString());
            p.put("aws.access-key", accessKey(service));
        }
        switch (service) {
            case POSTS -> {
                p.put("posts.fanout-queue", queue("feed-fanout"));
                p.put("posts.relay-interval", "20ms");
                p.put("posts.feed-url", uri(Service.FEED).toString());
                for (int i = 0; i < 3; i++) {
                    p.put("posts.redis.nodes[" + i + "]", Infra.redis().get(i).toString());
                }
                p.put("posts.redis.prefix", cachePrefix());
                p.put("posts.redis.timeout", "2s");
            }
            case FOLLOWS -> {
                p.put("follows.follows-queue", queue("feed-follows"));
                p.put("follows.relay-interval", "20ms");
                p.put("follows.celebrity-refresh", "200ms");
            }
            case FEED -> {
                p.put("feed.services.posts", asFeedSeesIt(Service.POSTS));
                p.put("feed.services.follows", asFeedSeesIt(Service.FOLLOWS));
                // Generous: a busy test machine is not an outage. Episode 11 sets the real ones.
                p.put("feed.services.connect-timeout", "2s");
                p.put("feed.services.optional-timeout", "5s");
                p.put("feed.services.posts-timeout", "5s");
                p.put("feed.services.bulk-timeout", "10s");
                p.put("feed.celebrity-list-ttl", "200ms");
                p.put("feed.celebrity-posts-ttl", "200ms");
                p.put("feed.queues.fanout", queue("feed-fanout"));
                p.put("feed.queues.chunks", queue("feed-fanout-chunks"));
                p.put("feed.queues.follows", queue("feed-follows"));
                p.put("feed.queues.dead-letters", queue("feed-dead-letters"));
                p.put("feed.queues.follow-delay", "0s");
                p.put("feed.queues.long-poll", "1s");
            }
            case GATEWAY -> {
                p.put("gateway.services.posts", uri(Service.POSTS).toString());
                p.put("gateway.services.follows", uri(Service.FOLLOWS).toString());
                p.put("gateway.services.feed", uri(Service.FEED).toString());
                p.put("spring.http.clients.read-timeout", "15s");
            }
        }
        p.putAll(options.properties.getOrDefault(service, Map.of()));
        return p;
    }

    private static int freePort() {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
