package com.engineeringwithspringboot.showcase.paymentsystem.network;

import java.security.Security;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * NOT part of Copperbell: a stand-in for the card network and the banks behind it. It approves or declines by card
 * number, answers inquiries by our reference, takes reversals, and writes the day's settlement file; its demo API loses
 * answers on purpose. It stores the last four digits only.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class NetworkApplication {

    /** The config file's name: the services share a classpath in the end-to-end test. */
    public static final String CONFIG_NAME = "card-network";

    public static void main(String[] args) {
        // A name that didn't resolve (a database restarting) is looked up again after 1 s, not Java's 10.
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        new SpringApplicationBuilder(NetworkApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
