package com.engineeringwithspringboot.paymentsystem.reconciliation.ledger;

import com.engineeringwithspringboot.paymentsystem.reconciliation.ReconciliationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** Episode 10's option: {@code reconciliation.ledger}. */
@Configuration
class LedgerConfig {

    @Bean
    Ledger ledger(ReconciliationProperties properties, JdbcClient jdbc, TransactionTemplate transactions) {
        return switch (properties.ledger()) {
            case BALANCE_TABLE -> new BalanceTable(jdbc);
            case DOUBLE_ENTRY -> new DoubleEntry(jdbc, transactions);
        };
    }
}
