package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.core.env.Environment;

/** Another instance of the gateway in this JVM, with the first one's Redis, services and accounts. */
record SecondGateway(ServletWebServerApplicationContext context) implements AutoCloseable {

    private static final List<String> SHARED = List.of("REDIS_HOST", "REDIS_PORT", "REDIS_PASSWORD", "PAYMENTS_URL",
            "VAULT_URL", "RECONCILIATION_URL", "WEBHOOKS_URL", "GATEWAY_TO_PAYMENTS_TOKEN", "GATEWAY_TO_VAULT_TOKEN",
            "GATEWAY_TO_RECONCILIATION_TOKEN", "GATEWAY_TO_WEBHOOKS_TOKEN", "DASHBOARD_DEMO_PASSWORD",
            "DASHBOARD_OTHER_PASSWORD", "DASHBOARD_OPERATOR_PASSWORD");

    static SecondGateway start(Environment first, String... others) {
        var arguments = new ArrayList<>(List.of("--spring.config.name=gateway", "--server.port=0",
                "--management.server.port=0", "--management.tracing.export.enabled=false", "--LOG_FORMAT="));
        SHARED.forEach(name -> arguments.add("--" + name + "=" + first.getRequiredProperty(name)));
        for (var other : others) {
            arguments.add("--" + other);
        }
        return new SecondGateway((ServletWebServerApplicationContext)
                new SpringApplicationBuilder(GatewayApplication.class).run(arguments.toArray(String[]::new)));
    }

    int port() {
        return context.getWebServer().getPort();
    }

    @Override
    public void close() {
        context.close();
    }
}
