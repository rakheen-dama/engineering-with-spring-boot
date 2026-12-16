package com.engineeringwithspringboot.digitalwallet.notification;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;

/**
 * Fire and forget: users hear about their completed transactions. A separate service so that being slow or down
 * never touches money movement (episode 6).
 */
@SpringBootApplication
public class NotificationApplication {

    public static final String CONFIG_NAME = "notification-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(NotificationApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
