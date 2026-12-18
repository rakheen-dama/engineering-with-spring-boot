package com.engineeringwithspringboot.showcase.paymentsystem.shop.copperbell;

import com.engineeringwithspringboot.showcase.paymentsystem.shop.ShopProperties;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Copperbell's API as any merchant's server calls it: every request signed, with a deadline for the whole call. */
@Component
public class Copperbell {

    /** @param body never null; a missing node if the answer wasn't JSON */
    public record Answer(int status, JsonNode body) {

        public String text(String field) {
            return body.path(field).asStringOpt().orElse(null);
        }
    }

    private static final Logger log = LoggerFactory.getLogger(Copperbell.class);

    private final RestClient rest;
    private final ShopProperties properties;
    private final JsonMapper json;

    Copperbell(RestClient.Builder builder, ShopProperties properties, JsonMapper json) {
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(properties.connectTimeout()).build());
        requests.setReadTimeout(properties.timeout());
        this.rest = builder.requestFactory(requests).build();
        this.properties = properties;
        this.json = json;
    }

    public Optional<Answer> get(String path) {
        return send(HttpMethod.GET, path, null, new byte[0]);
    }

    public Optional<Answer> delete(String path) {
        return send(HttpMethod.DELETE, path, null, new byte[0]);
    }

    public Optional<Answer> post(String path, String idempotencyKey, byte[] body) {
        return send(HttpMethod.POST, path, idempotencyKey, body);
    }

    /** Empty: no answer, so nobody here knows whether Copperbell got it. The bytes signed are the bytes sent. */
    private Optional<Answer> send(HttpMethod method, String path, String idempotencyKey, byte[] body) {
        var timestamp = String.valueOf(Instant.now().getEpochSecond());
        var nonce = UUID.randomUUID().toString();
        var request = rest.method(method).uri(URI.create(properties.copperbellUrl() + path)).headers(headers -> {
            headers.set("X-Api-Key", properties.publishableKey());
            headers.set("X-Timestamp", timestamp);
            headers.set("X-Nonce", nonce);
            headers.set("X-Signature", Signing.request(properties.secretKey(), timestamp, nonce, method.name(), path,
                    idempotencyKey, body));
            if (idempotencyKey != null) {
                headers.set("Idempotency-Key", idempotencyKey);
            }
        });
        if (body.length > 0) {
            request.contentType(MediaType.APPLICATION_JSON).body(body);
        }
        try {
            return Optional.of(request.exchange((sent, response) ->
                    new Answer(response.getStatusCode().value(), read(response.getBody().readAllBytes()))));
        } catch (RestClientException e) {
            log.warn("no answer from Copperbell to {} {}: {}", method, path, e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private JsonNode read(byte[] body) {
        try {
            return json.readTree(body);
        } catch (JacksonException e) {
            return json.missingNode();
        }
    }
}
