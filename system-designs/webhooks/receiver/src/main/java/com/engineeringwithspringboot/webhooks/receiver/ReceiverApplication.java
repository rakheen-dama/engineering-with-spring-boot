package com.engineeringwithspringboot.webhooks.receiver;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * The customer's application, outside the provider's system: a merchant's back office that mirrors its orders and
 * books revenue from webhooks. Its hooks ({@code /hooks/{name}}) verify, de-duplicate and apply what arrives; its
 * admin API makes a hook misbehave on purpose (fail, hold, refuse the challenge) and shows what arrived.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class ReceiverApplication {

    public static final String CONFIG_NAME = "receiver";

    public static void main(String[] args) {
        new SpringApplicationBuilder(ReceiverApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
