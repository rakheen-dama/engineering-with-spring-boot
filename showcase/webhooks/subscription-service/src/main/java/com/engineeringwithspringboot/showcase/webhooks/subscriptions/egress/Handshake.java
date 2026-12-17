package com.engineeringwithspringboot.showcase.webhooks.subscriptions.egress;

import java.net.URI;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Proves that whoever registers a URL controls it, before it receives any event (as Slack's url_verification and
 * Meta's hub.challenge do): POST a random challenge, expect it echoed back. Without it, anyone could point a
 * merchant's events at someone else's server.
 */
@Component
public class Handshake {

    public record Result(boolean ok, String message) {
    }

    private final RestClient http;
    private final JsonMapper json;

    Handshake(@Qualifier("handshakeClient") RestClient http, JsonMapper json) {
        this.http = http;
        this.json = json;
    }

    public Result challenge(String url) {
        var challenge = UUID.randomUUID().toString();
        try {
            // URI.create: the registered URL, byte for byte (a String would be expanded and encoded as a template).
            return http.post().uri(URI.create(url)).contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(Map.of("type", "endpoint.verification", "challenge", challenge)))
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        var body = new String(response.getBody().readNBytes(4096));   // a challenge fits
                        boolean echoed = status / 100 == 2 && challenge.equals(echoed(body));
                        // The response body is never shown: it may come from somewhere the merchant shouldn't see.
                        return new Result(echoed, echoed ? "verified" : "challenge not echoed (HTTP " + status + ")");
                    });
        } catch (RuntimeException e) {
            var cause = e.getCause() != null ? e.getCause() : e;
            return new Result(false, cause instanceof GuardedDnsResolver.BlockedAddressException
                    ? cause.getMessage() : "unreachable: " + cause.getClass().getSimpleName());
        }
    }

    private String echoed(String body) {
        try {
            var node = json.readTree(body).get("challenge");
            return node == null ? null : node.asString();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
