package com.engineeringwithspringboot.showcase.paymentsystem.shop;

import java.security.Security;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * NOT part of Copperbell: a stand-in for a customer of ours, the shop Demo Mugs. A checkout page with Copperbell's card
 * fields in it, the shop's server (which signs its requests as any merchant would), and its webhook receiver. It keeps
 * what its server received, so anyone can check that no card number was among it.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class ShopApplication {

    /** The config file's name: the services share a classpath in the end-to-end test. */
    public static final String CONFIG_NAME = "demo-shop";

    public static void main(String[] args) {
        // A name that didn't resolve (a database restarting) is looked up again after 1 s, not Java's 10.
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        new SpringApplicationBuilder(ShopApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
