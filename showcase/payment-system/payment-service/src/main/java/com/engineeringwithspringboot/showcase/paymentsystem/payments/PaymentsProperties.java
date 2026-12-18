package com.engineeringwithspringboot.showcase.paymentsystem.payments;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param secretsKey           AES key in hex (16 or 32 bytes): merchants' signing keys are stored encrypted with it
 * @param vault                card-vault, and the deadline of a whole authorize call
 * @param abandonedAfter       a charge still {@code pending} after this is turned {@code unknown}: whoever ran it is gone
 * @param sweepInterval        how often abandoned charges are looked for
 * @param idempotencyRetention how long idempotency keys are kept
 * @param seedDemoMerchants    create the two demo merchants at startup when missing (local runs)
 * @param demoShop             the keys of the demo shop's merchant, {@code m_demo}
 */
@ConfigurationProperties("payments")
public record PaymentsProperties(String secretsKey, Vault vault, Duration abandonedAfter, Duration sweepInterval,
                                 Duration idempotencyRetention, boolean seedDemoMerchants, DemoShop demoShop,
                                 ChangeStream changeStream) {

    public record Vault(URI url, String token, Duration connectTimeout, Duration timeout) {
    }

    public record DemoShop(String publishableKey, String secretKey) {
    }

    /**
     * The change stream: this service owns the tables, the publication (Flyway) and so the slot, and registers the
     * Debezium connector that reads them.
     *
     * @param createTopics      declare the two topics at startup
     * @param registerConnector register the connector and keep it running (a background loop)
     * @param databaseHost      the database as Kafka Connect reaches it
     * @param checkInterval     how often the connector is looked at (and a failed one restarted)
     */
    public record ChangeStream(boolean createTopics, boolean registerConnector, URI connectUrl, String connector,
                               String slot, String topicPrefix, int partitions, short topicReplicas, Duration heartbeat,
                               String databaseHost, int databasePort, String databaseName, String databaseUser,
                               Duration checkInterval) {
    }
}
