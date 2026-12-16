package com.engineeringwithspringboot.paymentsystem.merchant;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * The merchant's server-side client for the payment system's API: what a merchant's integration library does. It
 * authenticates every request with the secret key: as a bearer token ({@code api-key}), or by signing the request
 * ({@code signed}: HMAC-SHA256 over timestamp, nonce, method, path and the body's hash; the key never travels).
 */
@Component
public class ApiClient {

    private final RestClient http;
    private final MerchantProperties properties;

    ApiClient(RestClient.Builder builder, MerchantProperties properties) {
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(Duration.ofSeconds(2));
        requests.setReadTimeout(Duration.ofSeconds(20));
        this.http = builder.clone().baseUrl(properties.gatewayUrl().toString()).requestFactory(requests).build();
        this.properties = properties;
    }

    public JsonNode post(String path, String body, String idempotencyKey) {
        var request = http.post().uri(path).contentType(MediaType.APPLICATION_JSON).body(body);
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        var bytes = body.getBytes(StandardCharsets.UTF_8);
        return authenticate(request, HttpMethod.POST, path, bytes).retrieve().body(JsonNode.class);
    }

    public JsonNode get(String path) {
        return authenticate(http.get().uri(path), HttpMethod.GET, path, new byte[0]).retrieve().body(JsonNode.class);
    }

    private RestClient.RequestHeadersSpec<?> authenticate(RestClient.RequestHeadersSpec<?> request, HttpMethod method,
                                                          String path, byte[] body) {
        if (properties.auth() == MerchantProperties.Auth.API_KEY) {
            return request.header("Authorization", "Bearer " + properties.secretKey());
        }
        var timestamp = String.valueOf(Instant.now().getEpochSecond());
        var nonce = UUID.randomUUID().toString();
        return request.headers(h -> {
            h.set("X-Api-Key", properties.publishableKey());
            h.set("X-Timestamp", timestamp);
            h.set("X-Nonce", nonce);
            h.set("X-Signature", "v1=" + sign(properties.secretKey(), timestamp, nonce, method.name(), path, body));
        });
    }

    /** Hex HMAC-SHA256 over {@code timestamp \n nonce \n METHOD \n path \n sha256(body)}. */
    public static String sign(String secret, String timestamp, String nonce, String method, String path, byte[] body) {
        try {
            var bodyHash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(String.join("\n", timestamp, nonce, method, path, bodyHash)
                    .getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
