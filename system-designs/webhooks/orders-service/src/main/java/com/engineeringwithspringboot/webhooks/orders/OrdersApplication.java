package com.engineeringwithspringboot.webhooks.orders;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * The provider's product: a shop where merchants (accounts) take orders. Every change to an order becomes an event
 * on {@code orders.events}; this service knows nothing about webhooks or who subscribed.
 */
@SpringBootApplication
@EnableScheduling
public class OrdersApplication {

    /** The config file's name ({@code orders-service.yaml}): the services share one classpath in the system tests. */
    public static final String CONFIG_NAME = "orders-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(OrdersApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
