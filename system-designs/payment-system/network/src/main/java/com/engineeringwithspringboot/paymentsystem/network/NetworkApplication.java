package com.engineeringwithspringboot.paymentsystem.network;

import java.time.InstantSource;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;

/**
 * The outside world: a card network with its issuers behind it. Not part of the payment system. It authorizes
 * (approves or declines by card number), answers status inquiries by our reference, takes reversals, and writes the
 * day's settlement file. Its admin API switches faults on and reports what it approved, per order.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class NetworkApplication {

    public static final String CONFIG_NAME = "network";

    public static void main(String[] args) {
        new SpringApplicationBuilder(NetworkApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }

    @Bean
    @ConditionalOnMissingBean
    InstantSource clock() {
        return InstantSource.system();
    }
}
