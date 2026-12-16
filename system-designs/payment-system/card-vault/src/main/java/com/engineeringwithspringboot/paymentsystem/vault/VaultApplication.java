package com.engineeringwithspringboot.paymentsystem.vault;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * The PCI zone: the one service that ever holds a card number. It serves the card fields (an iframe on our origin),
 * turns cards into tokens, keeps them encrypted, and is the only service connected to the card network. Every other
 * service handles tokens. Stripe runs its card vault the same way, apart from the rest of its services
 * (https://docs.stripe.com/security).
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class VaultApplication {

    public static final String CONFIG_NAME = "card-vault";

    public static void main(String[] args) {
        new SpringApplicationBuilder(VaultApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
