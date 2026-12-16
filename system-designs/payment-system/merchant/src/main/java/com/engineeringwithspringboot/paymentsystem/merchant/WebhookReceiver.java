package com.engineeringwithspringboot.paymentsystem.merchant;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * The shop's webhook endpoint. At startup it registers itself with the payment system (and keeps the secret it gets
 * back); each delivery's signature is checked against that secret, with a 5-minute tolerance on its timestamp.
 * {@code down} makes it answer 503, as a shop mid-deploy would (episode 9).
 */
@RestController
class WebhookReceiver implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(WebhookReceiver.class);
    private static final Duration TOLERANCE = Duration.ofMinutes(5);

    private final ApiClient api;
    private final Recorder recorder;
    private final MerchantProperties properties;
    private final JsonMapper json;
    private final AtomicReference<String> secret = new AtomicReference<>();
    final AtomicBoolean down = new AtomicBoolean();

    WebhookReceiver(ApiClient api, Recorder recorder, MerchantProperties properties, JsonMapper json) {
        this.api = api;
        this.recorder = recorder;
        this.properties = properties;
        this.json = json;
    }

    /** Registers in the background, retrying: under compose, webhook-service may not be up yet. */
    @Override
    public void run(ApplicationArguments args) {
        if (!properties.registerWebhooks()) {
            return;
        }
        Thread.ofVirtual().name("webhook-registration").start(() -> {
            for (int attempt = 1; attempt <= 120 && secret.get() == null; attempt++) {
                try {
                    var created = api.post("/v1/webhook-endpoints",
                            json.writeValueAsString(Map.of("url", properties.publicUrl() + "/webhooks")), null);
                    secret.set(created.path("secret").asString());
                    log.info("webhook endpoint {} registered", created.path("id").asString());
                } catch (RuntimeException e) {
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException interrupted) {
                        return;
                    }
                }
            }
        });
    }

    boolean registered() {
        return secret.get() != null;
    }

    @PostMapping("/webhooks")
    ResponseEntity<Void> receive(@RequestHeader(value = "Payments-Signature", required = false) String signature,
                                 @RequestBody String body) {
        if (down.get()) {
            return ResponseEntity.status(503).build();
        }
        var verified = verify(signature, body);
        var event = json.readTree(body);
        recorder.webhook(new Recorder.Webhook(Instant.now(), event.path("id").asString(), event.path("type").asString(),
                verified, body));
        return verified ? ResponseEntity.ok().build() : ResponseEntity.badRequest().build();
    }

    /** {@code t=<seconds>,v1=<hex>}: HMAC-SHA256 of {@code t + "." + body}, and t within the tolerance. */
    private boolean verify(String header, String body) {
        var key = secret.get();
        if (header == null || key == null) {
            return false;
        }
        String t = null;
        String v1 = null;
        for (var part : header.split(",")) {
            if (part.startsWith("t=")) {
                t = part.substring(2);
            } else if (part.startsWith("v1=")) {
                v1 = part.substring(3);
            }
        }
        if (t == null || v1 == null) {
            return false;
        }
        try {
            if (Duration.between(Instant.ofEpochSecond(Long.parseLong(t)), Instant.now()).abs().compareTo(TOLERANCE) > 0) {
                return false;
            }
            var mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            var expected = java.util.HexFormat.of().formatHex(mac.doFinal((t + "." + body).getBytes(StandardCharsets.UTF_8)));
            return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), v1.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return false;
        }
    }
}
