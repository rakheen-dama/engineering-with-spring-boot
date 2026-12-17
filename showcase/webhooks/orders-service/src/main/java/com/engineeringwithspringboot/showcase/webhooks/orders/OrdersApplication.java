package com.engineeringwithspringboot.showcase.webhooks.orders;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * The store: merchants (accounts) create, pay and ship orders. Every change to an order becomes an event on
 * {@code orders.events}, through the outbox; this service knows nothing about webhooks or who subscribed.
 */
@SpringBootApplication
@EnableScheduling
public class OrdersApplication {

    /** The config file's name ({@code orders-service.yaml}): the end-to-end test runs every service in one JVM. */
    public static final String CONFIG_NAME = "orders-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(OrdersApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
