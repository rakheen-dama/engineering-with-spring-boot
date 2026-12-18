package com.engineeringwithspringboot.showcase.paymentsystem.webhooks;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Tells merchants about their payments: their webhook endpoints, and one stored delivery per endpoint for every status
 * change it reads from the change stream, signed and retried until delivered. It calls addresses merchants choose, so it
 * runs apart and is the only service with a way to the internet.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class WebhooksApplication {

    /** The config file's name: the services share a classpath in the end-to-end test. */
    public static final String CONFIG_NAME = "webhook-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(WebhooksApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
