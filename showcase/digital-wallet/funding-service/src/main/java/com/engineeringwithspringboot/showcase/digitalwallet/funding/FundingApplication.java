package com.engineeringwithspringboot.showcase.digitalwallet.funding;

import java.security.Security;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Money in and out. It waits for a payment network that is slow and sometimes silent, so the wallet never has to: no
 * database connection is held while it asks. What an unanswered charge or payout came to is found out by a worker that
 * keeps asking; the network's events only wake it.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class FundingApplication {

    /** The config file's name: the services share a classpath in the end-to-end test. */
    public static final String CONFIG_NAME = "funding-service";

    public static void main(String[] args) {
        // A name that didn't resolve (a database restarting) is looked up again after 1 s, not Java's 10.
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        new SpringApplicationBuilder(FundingApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
