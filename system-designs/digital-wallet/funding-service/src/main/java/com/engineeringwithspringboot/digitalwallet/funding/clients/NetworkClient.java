package com.engineeringwithspringboot.digitalwallet.funding.clients;

import com.engineeringwithspringboot.digitalwallet.funding.FundingProperties;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** The payment network's API (contracts/payment-network.md), with a timeout on every call. */
@Component
public class NetworkClient {

    public record Charge(String id, long amount, String card, String reference, String status) {
    }

    public record Payout(String id, long amount, String bankAccount, String reference, String status) {
    }

    record ChargeRequest(long amount, String card, String reference) {
    }

    record PayoutRequest(long amount, String bankAccount, String reference) {
    }

    private final RestClient network;
    private final int attempts;

    NetworkClient(RestClient.Builder builder, FundingProperties properties) {
        this.network = Http.client(builder, properties.network().url(), properties.network().timeout());
        this.attempts = properties.network().attempts();
    }

    /**
     * Charges a card, trying up to {@code attempts} times when no answer comes. {@code key} is asked for a key before
     * every try: whether a retry reuses the first try's key is episode 7b's question.
     */
    public Charge charge(Supplier<String> key, long amount, String card, String reference) {
        RestClientException last = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                return network.post().uri("/v1/charges").header("Idempotency-Key", key.get())
                        .body(new ChargeRequest(amount, card, reference)).retrieve().body(Charge.class);
            } catch (HttpClientErrorException e) {
                throw e;
            } catch (RestClientException e) {
                last = e;
            }
        }
        throw last;
    }

    /**
     * Sends a payout: one try. With no answer, the outcome is unknown (the network may have paid it): the caller
     * decides what that means (episode 9), and the webhook or the reconciler settles it.
     */
    public Payout payout(String key, long amount, String bankAccount, String reference) {
        return network.post().uri("/v1/payouts").header("Idempotency-Key", key)
                .body(new PayoutRequest(amount, bankAccount, reference)).retrieve().body(Payout.class);
    }

    public Optional<Charge> charge(String id) {
        try {
            return Optional.ofNullable(network.get().uri("/v1/charges/{id}", id).retrieve().body(Charge.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    public List<Charge> chargesFor(String reference) {
        return network.get().uri("/v1/charges?reference={r}", reference).retrieve()
                .body(new ParameterizedTypeReference<List<Charge>>() { });
    }

    public List<Payout> payoutsFor(String reference) {
        return network.get().uri("/v1/payouts?reference={r}", reference).retrieve()
                .body(new ParameterizedTypeReference<List<Payout>>() { });
    }
}
