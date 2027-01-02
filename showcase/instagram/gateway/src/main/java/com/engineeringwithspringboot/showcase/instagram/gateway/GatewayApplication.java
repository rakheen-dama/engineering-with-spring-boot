package com.engineeringwithspringboot.showcase.instagram.gateway;

import java.security.Security;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.webmvc.autoconfigure.error.ErrorMvcAutoConfiguration;

/**
 * The one entry point. It serves the UI (built into this jar), says who is calling, once for every service behind it, and
 * routes each path to the service that owns it (contracts/README.md, "Who owns what").
 */
@SpringBootApplication(exclude = ErrorMvcAutoConfiguration.class)     // errors are ProblemDetail (web), not its page
@ConfigurationPropertiesScan
public class GatewayApplication {

    /** The config file's name: the services share a classpath in the end-to-end test. */
    public static final String CONFIG_NAME = "gateway";

    public static void main(String[] args) {
        // A name that didn't resolve (a container restarting) is looked up again after 1 s, not Java's 10.
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        // A copy of a service that was started is known after 5 s, not Java's 30.
        Security.setProperty("networkaddress.cache.ttl", "5");
        new SpringApplicationBuilder(GatewayApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
