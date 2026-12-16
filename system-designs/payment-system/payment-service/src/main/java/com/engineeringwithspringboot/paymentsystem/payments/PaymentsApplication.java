package com.engineeringwithspringboot.paymentsystem.payments;

import java.time.InstantSource;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;

/**
 * The merchant-facing core: merchants and their keys, PaymentIntents and the transactions that try to pay them. It
 * owns the state machine and the idempotency keys, never stores a card number (card-vault does), and its tables'
 * changes leave through the database's write-ahead log (Debezium), not through code here.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class PaymentsApplication {

    /** The config file's name ({@code payment-service.yaml}): the services share a classpath in the system tests. */
    public static final String CONFIG_NAME = "payment-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(PaymentsApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }

    @Bean
    @ConditionalOnMissingBean
    InstantSource clock() {
        return InstantSource.system();
    }
}
