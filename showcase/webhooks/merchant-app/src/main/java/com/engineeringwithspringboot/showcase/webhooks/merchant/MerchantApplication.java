package com.engineeringwithspringboot.showcase.webhooks.merchant;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * The demo merchant's server. NOT part of the platform: it stands in for the server a merchant runs, the one the
 * platform's webhooks go to. Its hooks ({@code /hooks/{name}}) verify each webhook (Standard Webhooks), apply it once
 * (by {@code webhook-id}), keep the newest version of each order, and book revenue on {@code order.paid}. Its admin
 * API ({@code /admin/**}) shows what arrived and makes a hook misbehave on purpose (fail, hold, refuse the
 * challenge), so the platform's retries, circuit breaker and dead letters can be watched from the outside.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class MerchantApplication {

    public static final String CONFIG_NAME = "merchant-app";

    public static void main(String[] args) {
        new SpringApplicationBuilder(MerchantApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
