package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation;

import java.security.Security;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * What happens after the fact, from payment-service's change stream: the append-only history, the questions to the card
 * network about charges with no answer, the daily settlement file matched line by line, and the double-entry ledger.
 * It settles a charge by asking payment-service to, never in its database.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class ReconciliationApplication {

    /** The config file's name: the services share a classpath in the end-to-end test. */
    public static final String CONFIG_NAME = "reconciliation-service";

    public static void main(String[] args) {
        // A name that didn't resolve (a database restarting) is looked up again after 1 s, not Java's 10.
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        new SpringApplicationBuilder(ReconciliationApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
