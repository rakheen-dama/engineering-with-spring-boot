package com.engineeringwithspringboot.paymentsystem.reconciliation;

import java.time.InstantSource;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.util.backoff.FixedBackOff;

/**
 * Downstream of payment-service's change stream. It keeps the audit history (every committed change, from the
 * write-ahead log), a copy of the transactions, and makes our records agree with the network's: it asks the network
 * about transactions whose outcome is unknown, and matches the daily settlement file line by line. It never reads
 * payment-service's database; it settles a transaction by asking payment-service to.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class ReconciliationApplication {

    public static final String CONFIG_NAME = "reconciliation-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(ReconciliationApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }

    @Bean
    @ConditionalOnMissingBean
    InstantSource clock() {
        return InstantSource.system();
    }

    /** A change that can't be stored is retried, every second, until it can: skipping it would leave a gap in the history. */
    @Bean
    CommonErrorHandler errorHandler() {
        return new DefaultErrorHandler(new FixedBackOff(1000, FixedBackOff.UNLIMITED_ATTEMPTS));
    }
}
