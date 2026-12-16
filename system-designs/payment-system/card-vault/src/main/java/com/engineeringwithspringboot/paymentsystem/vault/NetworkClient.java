package com.engineeringwithspringboot.paymentsystem.vault;

import java.time.Duration;
import java.util.Optional;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * The connection to the card network (a private link speaking ISO 8583 in real life; JSON over HTTP to the
 * stand-in here). Calls time out after {@code vault.network.timeout} and are not retried: an authorization that got no
 * answer is reported as such, and payment-service's timeout policy decides what that means.
 */
@Component
public class NetworkClient {

    public record AuthorizationRequest(String reference, String order, String merchant, String pan, int expMonth,
                                       int expYear, long amount, String currency) {
        @Override
        public String toString() {
            return "AuthorizationRequest[" + reference + "]";
        }
    }

    public record Authorization(String reference, String status, String authCode, String declineCode) {
    }

    /** No answer within the timeout: the network may or may not have acted. */
    public static class NoAnswer extends RuntimeException {
        NoAnswer(Throwable cause) {
            super(cause.toString(), cause, false, false);
        }
    }

    private final RestClient rest;

    NetworkClient(RestClient.Builder builder, VaultProperties properties) {
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(Duration.ofSeconds(1));
        requests.setReadTimeout(properties.network().timeout());
        this.rest = builder.clone().baseUrl(properties.network().url().toString()).requestFactory(requests).build();
    }

    public Authorization authorize(AuthorizationRequest request) {
        try {
            return rest.post().uri("/authorizations").body(request).retrieve().body(Authorization.class);
        } catch (RuntimeException e) {
            throw new NoAnswer(e);
        }
    }

    /** Empty: the network has no authorization under {@code reference} (nothing to reverse). */
    public Optional<Authorization> reverse(String reference) {
        try {
            return Optional.ofNullable(rest.post().uri("/reversals").body(new Reversal(reference)).retrieve()
                    .body(Authorization.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        } catch (RuntimeException e) {
            throw new NoAnswer(e);
        }
    }

    record Reversal(String reference) {
    }
}
