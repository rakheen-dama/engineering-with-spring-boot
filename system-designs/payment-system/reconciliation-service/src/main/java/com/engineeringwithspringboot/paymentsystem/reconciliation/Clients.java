package com.engineeringwithspringboot.paymentsystem.reconciliation;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * The two services reconciliation talks to, each call with a timeout: the network (inquiries and settlement files;
 * no card data, so not through card-vault) and payment-service (to settle a transaction; never its database).
 */
@Component
public class Clients {

    /** The network's record of one authorization. {@code status}: APPROVED | DECLINED | REVERSED. */
    public record Authorization(String reference, String order, String merchant, long amount, String currency,
                                String status, String authCode, String declineCode) {
    }

    public record SettlementFile(LocalDate date, Instant cutoff, List<Authorization> lines) {
    }

    record Resolution(String status, String authCode, String declineCode, String resolvedBy) {
    }

    /** payment-service settled it differently already (409). */
    public static class AlreadySettled extends RuntimeException {
        AlreadySettled(String message) {
            super(message, null, false, false);
        }
    }

    private final RestClient network;
    private final RestClient payments;

    Clients(RestClient.Builder builder, ReconciliationProperties properties) {
        this.network = client(builder, properties.network());
        this.payments = client(builder, properties.payments());
    }

    /** Status inquiry. Empty: the network never received an authorization under this reference. */
    public Optional<Authorization> inquire(String reference) {
        try {
            return Optional.ofNullable(network.get().uri("/authorizations/{r}", reference).retrieve()
                    .body(Authorization.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    public SettlementFile settlementFile(LocalDate date) {
        return network.get().uri("/settlement-files/{date}", date).retrieve().body(SettlementFile.class);
    }

    /** Our transaction's status as payment-service has it now. */
    public String status(String transactionId) {
        return payments.get().uri("/internal/transactions/{id}", transactionId).retrieve()
                .body(tools.jackson.databind.JsonNode.class).path("status").asString();
    }

    /**
     * Voids whatever the network has under {@code reference}. For a reference it never received, the network keeps
     * the reversal, so an authorization still on its way is refused when it arrives.
     */
    public void reverse(String reference) {
        try {
            network.post().uri("/reversals").body(java.util.Map.of("reference", reference)).retrieve().toBodilessEntity();
        } catch (HttpClientErrorException.NotFound e) {
            // nothing to void: recorded by the network all the same
        }
    }

    /** Asks payment-service to record the outcome; {@code status}: succeeded | failed. */
    public void resolve(String transactionId, String status, String authCode, String declineCode, String resolvedBy) {
        try {
            payments.post().uri("/internal/transactions/{id}/resolve", transactionId)
                    .body(new Resolution(status, authCode, declineCode, resolvedBy)).retrieve().toBodilessEntity();
        } catch (HttpClientErrorException.Conflict e) {
            throw new AlreadySettled(e.getResponseBodyAsString());
        }
    }

    private static RestClient client(RestClient.Builder builder, ReconciliationProperties.Service service) {
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(Duration.ofSeconds(1));
        requests.setReadTimeout(service.timeout());
        return builder.clone().baseUrl(service.url().toString()).requestFactory(requests).build();
    }
}
