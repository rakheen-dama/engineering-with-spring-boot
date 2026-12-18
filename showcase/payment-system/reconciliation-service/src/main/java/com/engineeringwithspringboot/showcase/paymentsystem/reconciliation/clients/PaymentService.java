package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.clients;

import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.ReconciliationProperties;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** payment-service owns the charges: it is asked how one stands, and asked to settle one, never its database. */
@Component
public class PaymentService {

    private static final Pattern REFERENCE = Pattern.compile("tx_[0-9A-Za-z]{24}");

    /** A charge as payment-service has it now. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Charge(String id, String paymentIntent, String merchantId, long amount, String currency,
                         String status, String resolvedBy) {

        public boolean open() {
            return is("pending") || is("unknown");
        }

        public boolean is(String status) {
            return status.equals(this.status);
        }
    }

    /** What to settle a charge as: {@code status} succeeded or failed, {@code resolvedBy} inquiry or settlement. */
    public record Verdict(String status, String resolvedBy, String authCode, String declineCode, String last4) {
    }

    private final RestClient http;

    PaymentService(RestClient.Builder builder, ReconciliationProperties properties) {
        this.http = Http.client(builder, properties.payments());
    }

    /** Empty: no charge of ours has this reference. */
    public Optional<Charge> charge(String reference) {
        if (!REFERENCE.matcher(reference).matches()) {
            return Optional.empty();
        }
        return answered(() -> {
            try {
                return Optional.of(Objects.requireNonNull(http.get().uri("/internal/transactions/{id}", reference)
                        .retrieve().body(Charge.class)));
            } catch (HttpClientErrorException.NotFound e) {
                return Optional.empty();
            }
        });
    }

    /**
     * Settles an open charge, and returns it as it is afterwards. Repeating a verdict changes nothing. A charge that
     * was settled the other way before stays so: the caller compares the status with the one it asked for.
     */
    public Charge settle(String reference, Verdict verdict) {
        return answered(() -> {
            try {
                return Objects.requireNonNull(http.post().uri("/internal/transactions/{id}/resolution", reference)
                        .body(verdict).retrieve().body(Charge.class));
            } catch (HttpClientErrorException.Conflict e) {
                return charge(reference).orElseThrow(() -> e);
            }
        });
    }

    private static <T> T answered(Supplier<T> call) {
        try {
            return call.get();
        } catch (RestClientException | NullPointerException e) {
            throw new NoAnswer("payment-service", "payment-service-unavailable", e);
        }
    }
}
