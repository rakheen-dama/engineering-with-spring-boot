package com.engineeringwithspringboot.showcase.paymentsystem.vault;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param dataKey        AES key in hex (16 or 32 bytes): card numbers and the private key are stored encrypted with it
 * @param network        the card network, and the deadline of a whole authorization
 * @param shopOrigins    origins whose pages may embed the card fields (CSP {@code frame-ancestors})
 * @param tokenTtl       how long a token waits for its charge, and how old a ciphertext may be
 * @param tokenRetention how long a used token's row is kept, without its number
 * @param sweepInterval  how often numbers that outlived their use are looked for
 */
@ConfigurationProperties("vault")
public record VaultProperties(String dataKey, Network network, List<String> shopOrigins, Duration tokenTtl,
                              Duration tokenRetention, Duration sweepInterval) {

    public record Network(URI url, String token, Duration connectTimeout, Duration timeout) {
    }
}
