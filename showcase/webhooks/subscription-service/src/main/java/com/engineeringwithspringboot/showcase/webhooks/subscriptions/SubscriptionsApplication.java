package com.engineeringwithspringboot.showcase.webhooks.subscriptions;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * The control plane: merchants register webhook endpoints, prove they own the URL (challenge handshake), receive
 * a signing secret and rotate it. Every change is published to {@code webhook.subscriptions}, from which
 * delivery-service keeps its own copy: deliveries don't call this service.
 */
@SpringBootApplication
@EnableScheduling
@ConfigurationPropertiesScan
public class SubscriptionsApplication {

    public static final String CONFIG_NAME = "subscription-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(SubscriptionsApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
