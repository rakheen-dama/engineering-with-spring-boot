package com.engineeringwithspringboot.apigateway.support;

import com.engineeringwithspringboot.apigateway.ApiGatewayApplication;
import com.engineeringwithspringboot.apigateway.backend.Backends;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Episode 5: more copies of the gateway, as behind one load balancer. Each is its own Spring context with
 * its own memory, in front of the same backends (those the test's context started) and the same Redis.
 * Started once per JVM, closed when the JVM exits.
 */
public final class GatewayFleet {

    public static final int SIZE = 3;

    private static final List<Integer> PORTS = new ArrayList<>();

    private GatewayFleet() {
    }

    /** The test context's own port first, then the ports of {@code SIZE - 1} more gateways. */
    public static synchronized List<Integer> ports(ApplicationContext main, int mainPort) {
        if (PORTS.isEmpty()) {
            PORTS.add(mainPort);
            for (int i = 1; i < SIZE; i++) PORTS.add(port(start(main)));
        }
        if (PORTS.getFirst() != mainPort) throw new IllegalStateException("the fleet belongs to another test context");
        return List.copyOf(PORTS);
    }

    private static ConfigurableApplicationContext start(ApplicationContext main) {
        var env = main.getEnvironment();
        var properties = new LinkedHashMap<String, String>();
        properties.put("server.port", "0");
        properties.put("ewsb.backends.start", "false");
        var backends = main.getBean(Backends.class);
        backends.names().forEach(name -> properties.put("ewsb.backends.uris." + name, backends.uri(name).toString()));
        for (var key : List.of("ewsb.redis.uri", "ewsb.rate-limit.capacity", "ewsb.rate-limit.period",
                "ewsb.admin.allowed-networks")) {
            properties.put(key, env.getRequiredProperty(key));
        }
        // Command-line arguments outrank application.yaml.
        var args = properties.entrySet().stream().map(e -> "--" + e.getKey() + "=" + e.getValue()).toArray(String[]::new);
        var context = new SpringApplicationBuilder(ApiGatewayApplication.class).run(args);
        Runtime.getRuntime().addShutdownHook(new Thread(context::close));
        return context;
    }

    private static int port(ConfigurableApplicationContext context) {
        return Integer.parseInt(context.getEnvironment().getRequiredProperty("local.server.port"));
    }
}
