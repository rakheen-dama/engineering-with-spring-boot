package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.clients;

import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.ReconciliationProperties;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** What reconciliation asks of the card network. No card number is involved, so it doesn't go through the vault. */
@Component
public class CardNetwork {

    /** {@code status}: approved, declined or reversed. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Authorization(String reference, String last4, Long amount, String currency, String status,
                                String authCode, String declineCode) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Line(String reference, String order, String merchant, long amount, String currency, String authCode,
                       Instant at) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SettlementFile(LocalDate date, Instant cutoff, List<Line> lines) {
    }

    private final RestClient http;

    CardNetwork(RestClient.Builder builder, ReconciliationProperties properties) {
        this.http = Http.client(builder, properties.network());
    }

    /** What became of a reference. Empty: the network never received it. */
    public Optional<Authorization> inquire(String reference) {
        return answered(() -> {
            try {
                return Optional.of(Objects.requireNonNull(http.get().uri("/inquiries/{reference}", reference).retrieve()
                        .body(Authorization.class)));
            } catch (HttpClientErrorException.NotFound e) {
                return Optional.empty();
            }
        });
    }

    /**
     * Voids a reference. When this returns, no money will move under it: the network keeps the reversal of a reference
     * it never received (404), and refuses an authorization that arrives later.
     */
    public void reverse(String reference) {
        answered(() -> {
            try {
                return http.post().uri("/reversals").body(Map.of("reference", reference)).retrieve().toBodilessEntity();
            } catch (HttpClientErrorException.NotFound e) {
                return null;
            }
        });
    }

    public SettlementFile settlementFile(LocalDate date) {
        return answered(() -> Objects.requireNonNull(
                http.get().uri("/settlement-files/{date}", date).retrieve().body(SettlementFile.class)));
    }

    private static <T> T answered(Supplier<T> call) {
        try {
            return call.get();
        } catch (RestClientException | NullPointerException e) {
            throw new NoAnswer("the card network", "card-network-unavailable", e);
        }
    }
}
