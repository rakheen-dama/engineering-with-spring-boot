package com.engineeringwithspringboot.digitalwallet.funding.clients;

import com.engineeringwithspringboot.digitalwallet.funding.FundingProperties;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * wallet-service's internal postings. Each call has a timeout and a bounded number of tries, all with the same
 * idempotency key: a retry of a posting whose answer was lost is answered with the first posting, not a second one.
 */
@Component
public class WalletClient {

    public enum Kind { TOP_UP, PAYOUT_HOLD, PAYOUT_SETTLE, PAYOUT_REVERSE }

    record Posting(Kind kind, String accountId, long amount, String reference) {
    }

    private final RestClient wallet;
    private final int attempts;

    WalletClient(RestClient.Builder builder, FundingProperties properties) {
        this.wallet = Http.client(builder, properties.wallet().url(), properties.wallet().timeout());
        this.attempts = properties.wallet().attempts();
    }

    /** Posts, or throws {@link WalletRefused} (a 4xx: final) or a RestClientException (no answer after every try). */
    public void post(Kind kind, String accountId, long amount, String reference, String idempotencyKey) {
        RestClientException last = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                wallet.post().uri("/internal/postings").header("Idempotency-Key", idempotencyKey)
                        .body(new Posting(kind, accountId, amount, reference)).retrieve().toBodilessEntity();
                return;
            } catch (HttpClientErrorException e) {
                @SuppressWarnings("unchecked")
                Map<String, Map<String, String>> body = e.getResponseBodyAs(Map.class);
                var error = body == null ? Map.<String, String>of() : body.getOrDefault("error", Map.of());
                throw new WalletRefused(e.getStatusCode().value(), error.getOrDefault("type", "unknown"),
                        error.getOrDefault("message", ""));
            } catch (RestClientException e) {
                last = e;           // a timeout, a 5xx (a 503 retry from Postgres): the same key again
            }
        }
        throw last;
    }
}
