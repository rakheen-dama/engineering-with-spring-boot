package com.engineeringwithspringboot.paymentsystem.vault;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param dataKey base64 of the 256-bit AES key card numbers are encrypted with. It stands in for a key held in an HSM
 *                or KMS, never in config; the lesson here is who sees a card number, not key management.
 */
@ConfigurationProperties("vault")
public record VaultProperties(String dataKey, Network network) {

    /** The card network, and how long an authorization waits for it. */
    public record Network(URI url, Duration timeout) {
    }
}
