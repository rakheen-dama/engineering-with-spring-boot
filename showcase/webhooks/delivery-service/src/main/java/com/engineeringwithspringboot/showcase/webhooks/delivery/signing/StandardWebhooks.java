package com.engineeringwithspringboot.showcase.webhooks.delivery.signing;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Signs webhooks as Standard Webhooks 1.0 (symmetric) does: {@code v1,} + base64(HMAC-SHA256(secret,
 * id.timestamp.body)) (lesson episode 9). The id and the attempt's timestamp are signed with the body, so a replay
 * can't change the id, and a receiver that rejects old timestamps closes the replay window. One signature per
 * current secret, space-separated: during an overlapping rotation the receiver accepts either (episode 9b).
 */
@Component
public class StandardWebhooks {

    /**
     * @param webhookId the event id: the same on every attempt, the receiver's idempotency key
     * @param attemptAt when this attempt is made
     * @param body      exactly the bytes sent
     * @param secrets   the endpoint's signing secrets ({@code whsec_...}), newest first
     */
    public Map<String, String> headers(String webhookId, Instant attemptAt, byte[] body, List<String> secrets) {
        var timestamp = Long.toString(attemptAt.getEpochSecond());
        var signed = signedContent(webhookId, timestamp, body);
        var signatures = secrets.stream()
                .map(secret -> "v1," + Base64.getEncoder().encodeToString(Hmac.sha256(secret, signed)))
                .collect(Collectors.joining(" "));
        return Map.of("webhook-id", webhookId, "webhook-timestamp", timestamp, "webhook-signature", signatures);
    }

    private static byte[] signedContent(String id, String timestamp, byte[] body) {
        var out = new ByteArrayOutputStream();
        out.writeBytes((id + "." + timestamp + ".").getBytes(UTF_8));
        out.writeBytes(body);
        return out.toByteArray();
    }
}
