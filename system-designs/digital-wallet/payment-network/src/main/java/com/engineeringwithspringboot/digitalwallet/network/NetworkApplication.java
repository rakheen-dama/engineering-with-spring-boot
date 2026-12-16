package com.engineeringwithspringboot.digitalwallet.network;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * The outside world, not part of the wallet: a card processor and bank rails, as Stripe or an ACH processor would be.
 * Charges and payouts take an {@code Idempotency-Key} and keep the first answer for it; outcomes arrive later, by
 * signed webhooks that are retried until acknowledged.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class NetworkApplication {

    public static final String CONFIG_NAME = "payment-network";

    public static void main(String[] args) {
        new SpringApplicationBuilder(NetworkApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
