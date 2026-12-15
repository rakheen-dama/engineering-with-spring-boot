package com.engineeringwithspringboot.webhooks.delivery.signing;

import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 9. An HMAC of the body alone, in one header (the classic scheme). It proves who wrote the body and that
 * nobody changed it, and nothing else: the id and the time travel unsigned beside it. A request captured once can be
 * sent again with a fresh {@code webhook-id} (the receiver's duplicate check never sees it twice) or a week later,
 * and it still verifies.
 */
@Component
@ConditionalOnProperty(name = "delivery.signing", havingValue = "body-hmac")
class BodyHmacSigner implements Signer {

    @Override
    public Map<String, String> headers(String webhookId, Instant attemptAt, byte[] body, List<String> secrets) {
        return Map.of(
                "webhook-id", webhookId,
                "webhook-timestamp", Long.toString(attemptAt.getEpochSecond()),
                "x-webhook-signature", "sha256=" + HexFormat.of().formatHex(Hmac.sha256(secrets.getFirst(), body)));
    }
}
