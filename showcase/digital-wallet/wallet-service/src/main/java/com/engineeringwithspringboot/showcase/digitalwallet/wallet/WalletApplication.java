package com.engineeringwithspringboot.showcase.digitalwallet.wallet;

import java.security.Security;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * The ledger. Every movement of money is two or more entries that cancel out, written in the same database transaction
 * that changes the balances and records the event for notification-service. Nobody else writes to it: funding-service
 * asks for its postings over HTTP, with a key.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class WalletApplication {

    /** The config file's name: the services share a classpath in the end-to-end test. */
    public static final String CONFIG_NAME = "wallet-service";

    public static void main(String[] args) {
        // A name that didn't resolve (a database restarting) is looked up again after 1 s, not Java's 10.
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        new SpringApplicationBuilder(WalletApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
