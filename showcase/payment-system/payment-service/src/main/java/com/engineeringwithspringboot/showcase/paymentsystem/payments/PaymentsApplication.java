package com.engineeringwithspringboot.showcase.paymentsystem.payments;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Merchants, payment intents and the attempts to charge them: the state machine, the idempotency keys and the sweep of
 * abandoned charges. It never sees a card number (card-vault does), and its tables' changes leave through the database's
 * write-ahead log (Debezium), not through code here; it only registers the connector.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class PaymentsApplication {

    /** The config file's name: the services share a classpath in the end-to-end test. */
    public static final String CONFIG_NAME = "payment-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(PaymentsApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
