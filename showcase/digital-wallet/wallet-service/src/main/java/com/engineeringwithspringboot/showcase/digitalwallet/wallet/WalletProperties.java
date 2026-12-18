package com.engineeringwithspringboot.showcase.digitalwallet.wallet;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code wallet.*} part of wallet-service.yaml, which says what each is for. */
@ConfigurationProperties("wallet")
public record WalletProperties(Topic topic, Relay relay, LedgerCheck ledgerCheck) {

    public record Topic(String name, boolean create, int partitions, short replicas, Duration retention) {
    }

    public record Relay(Duration interval, int batch, Duration retention) {
    }

    public record LedgerCheck(Duration firstAfter, Duration interval, Duration timeout, Duration retention) {
    }
}
