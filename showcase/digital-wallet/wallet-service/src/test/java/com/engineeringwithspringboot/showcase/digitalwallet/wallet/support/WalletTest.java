package com.engineeringwithspringboot.showcase.digitalwallet.wallet.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The service as it runs, against its own database as its own user. Tests share it and use accounts of their own. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=wallet-service", "management.server.port=0", "management.tracing.export.enabled=false",
        "LOG_FORMAT=", "WALLET_DB_PASSWORD=" + Postgres.PASSWORD, "WALLET_OWNER_DB_PASSWORD=" + Postgres.PASSWORD,
        "WALLET_CREATE_TOPICS=false", "KAFKA_BOOTSTRAP_SERVERS=127.0.0.1:9", "wallet.ledger-check.first-after=1h",
        "GATEWAY_TO_WALLET_TOKEN=" + WalletTest.GATEWAY, "FUNDING_TO_WALLET_TOKEN=" + WalletTest.FUNDING})
public abstract class WalletTest {

    public static final String GATEWAY = "test-token-gateway-to-wallet";
    public static final String FUNDING = "test-token-funding-to-wallet";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("WALLET_DB_URL", () -> Postgres.url("wallet"));
    }
}
