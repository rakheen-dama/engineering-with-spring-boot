package com.engineeringwithspringboot.digitalwallet.wallet;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * The ledger. Every operation that moves money between two wallet accounts happens here, in one local transaction on
 * one database (or, from episode 12, on one shard; a transfer between shards is a saga between them).
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class WalletApplication {

    /** The config file's name ({@code wallet-service.yaml}): the services share a classpath in the system tests. */
    public static final String CONFIG_NAME = "wallet-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(WalletApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
