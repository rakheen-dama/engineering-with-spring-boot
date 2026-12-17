package com.engineeringwithspringboot.showcase.webhooks.delivery;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * The data plane. Consumes order events, finds who subscribed (its own copy of the endpoints), records one delivery
 * per endpoint, and its workers POST each one, signed, retrying failures until delivered or dead. Dispatcher and
 * workers are one service: they read the same data, and the two stages are a table of deliveries between the Kafka
 * consumer and the workers.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class DeliveryApplication {

    public static final String CONFIG_NAME = "delivery-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(DeliveryApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
