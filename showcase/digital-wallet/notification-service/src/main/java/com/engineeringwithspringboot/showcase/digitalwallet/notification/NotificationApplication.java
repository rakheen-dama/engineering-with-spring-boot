package com.engineeringwithspringboot.showcase.digitalwallet.notification;

import java.security.Security;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Tells people what happened to their money, from the events the wallet publishes. Money never waits for it: while it or
 * Kafka is down, the events wait in the wallet's outbox.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class NotificationApplication {

    /** The config file's name: the services share a classpath in the end-to-end test. */
    public static final String CONFIG_NAME = "notification-service";

    public static void main(String[] args) {
        // A name that didn't resolve (a database restarting) is looked up again after 1 s, not Java's 10.
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        new SpringApplicationBuilder(NotificationApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
