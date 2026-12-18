package com.engineeringwithspringboot.showcase.paymentsystem.vault;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * The card vault, the PCI boundary: the one process that ever holds a card number, and the only one that sends one to the
 * card network. It serves the card fields, turns an encrypted card into a token good for one charge, and erases the
 * number when that charge's network call ends.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class VaultApplication {

    /** The config file's name: the services share a classpath in the end-to-end test. */
    public static final String CONFIG_NAME = "card-vault";

    public static void main(String[] args) {
        new SpringApplicationBuilder(VaultApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
