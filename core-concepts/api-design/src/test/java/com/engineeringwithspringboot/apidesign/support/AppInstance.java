package com.engineeringwithspringboot.apidesign.support;

import com.engineeringwithspringboot.apidesign.ApiDesignApplication;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Another copy of the app, as if behind the same load balancer: its own memory, the same Postgres and Keycloak.
 * Episode 10 sends requests to both.
 */
public final class AppInstance implements AutoCloseable {

    private final ConfigurableApplicationContext context;

    private AppInstance(ConfigurableApplicationContext context) {
        this.context = context;
    }

    public static AppInstance startLike(ApplicationContext shared) {
        var db = shared.getBean(JdbcConnectionDetails.class);
        var env = shared.getEnvironment();
        var properties = new LinkedHashMap<String, String>(Map.of(
                "spring.datasource.url", db.getJdbcUrl(),
                "spring.datasource.username", db.getUsername(),
                "spring.datasource.password", db.getPassword(),
                "spring.datasource.hikari.maximum-pool-size", "5",
                "spring.security.oauth2.resourceserver.jwt.issuer-uri",
                env.getRequiredProperty("spring.security.oauth2.resourceserver.jwt.issuer-uri"),
                "spring.docker.compose.enabled", "false",
                "server.port", "0",
                "spring.grpc.server.port", "0"));
        var args = properties.entrySet().stream().map(e -> "--" + e.getKey() + "=" + e.getValue()).toArray(String[]::new);
        return new AppInstance(new SpringApplicationBuilder(ApiDesignApplication.class).run(args));
    }

    public int port() {
        return Integer.parseInt(context.getEnvironment().getRequiredProperty("local.server.port"));
    }

    @Override
    public void close() {
        context.close();
    }
}
