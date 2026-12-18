package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import java.security.Security;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/**
 * The one entry point. It serves the dashboard (built into this jar), establishes who is calling, once for every
 * service behind it, and routes each path to the service that owns it: merchants' servers by signed request on
 * {@code /v1}, people by sign-in on {@code /api}. Neither login opens the other's paths.
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)   // it makes up a user and logs its password
@ConfigurationPropertiesScan
public class GatewayApplication {

    /** The config file's name: the services share a classpath in the end-to-end test. */
    public static final String CONFIG_NAME = "gateway";

    public static void main(String[] args) {
        // A name that didn't resolve (a database restarting) is looked up again after 1 s, not Java's 10.
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        new SpringApplicationBuilder(GatewayApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
