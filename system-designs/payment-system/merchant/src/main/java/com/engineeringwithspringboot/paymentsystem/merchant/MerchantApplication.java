package com.engineeringwithspringboot.paymentsystem.merchant;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * The outside world: a merchant's shop (Demo Mugs). Its checkout page, its server (which calls the payment system's
 * API with the merchant's keys) and its webhook endpoint. Not part of the payment system. It records every request
 * its server receives: episode 3 asks whether a card number was among them.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class MerchantApplication {

    public static final String CONFIG_NAME = "merchant";

    public static void main(String[] args) {
        new SpringApplicationBuilder(MerchantApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
