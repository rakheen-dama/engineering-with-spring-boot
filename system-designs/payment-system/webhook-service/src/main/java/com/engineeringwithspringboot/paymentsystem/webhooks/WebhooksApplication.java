package com.engineeringwithspringboot.paymentsystem.webhooks;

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
 * Tells merchants about their payments. It owns their webhook endpoints (and the secrets that sign each delivery),
 * turns payment-service's change stream into events, and delivers them with retries. It calls URLs merchants control,
 * so it runs apart: a slow or down merchant holds up its deliveries, nobody's payments. The depth is in
 * system-designs/webhooks.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class WebhooksApplication {

    public static final String CONFIG_NAME = "webhook-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(WebhooksApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }

    @Bean
    @ConditionalOnMissingBean
    InstantSource clock() {
        return InstantSource.system();
    }

    @Bean
    CommonErrorHandler errorHandler() {
        return new DefaultErrorHandler(new FixedBackOff(1000, FixedBackOff.UNLIMITED_ATTEMPTS));
    }
}
