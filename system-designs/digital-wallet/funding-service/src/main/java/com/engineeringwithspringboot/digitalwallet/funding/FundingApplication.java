package com.engineeringwithspringboot.digitalwallet.funding;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Money in and out of the wallet through the payment network. A separate service because the network is slow,
 * sometimes down, and answers late: none of that may hold a wallet thread or a ledger lock. It owns the attempts and
 * the events; the wallet owns the money.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class FundingApplication {

    public static final String CONFIG_NAME = "funding-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(FundingApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
