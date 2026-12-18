package com.engineeringwithspringboot.showcase.paymentsystem.payments.charges;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.PaymentsProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.charges.Outcome.Card;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Http;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Asks card-vault to send an attempt to the card network. Asked once, never retried. Only two answers are certain: the
 * network's own, and the vault's word that it refused the token without asking the network. Everything else (504, any
 * other error, our deadline, a broken connection, an answer that makes no sense) is {@link Outcome.NoAnswer}.
 */
@Component
class VaultClient {

    private static final Logger log = LoggerFactory.getLogger(VaultClient.class);

    private record Request(String reference, String order, String merchantId, long amount, String currency, String token) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Answer(String status, String brand, String last4, String authCode, String declineCode,
                          Integer cardErasedAfterMs) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Problem(String code, String brand, String last4) {
    }

    private final RestClient rest;

    VaultClient(RestClient.Builder builder, PaymentsProperties properties) {
        var vault = properties.vault();
        this.rest = Http.client(builder.clone().defaultHeader("X-Caller-Token", vault.token()), vault.url(),
                vault.connectTimeout(), vault.timeout());
    }

    Outcome authorize(Transaction tx, String cardToken) {
        try {
            var answer = rest.post().uri("/internal/authorizations").contentType(MediaType.APPLICATION_JSON)
                    .body(new Request(tx.id(), tx.paymentIntentId(), tx.merchantId(), tx.amount(), tx.currency(), cardToken))
                    .retrieve().body(Answer.class);
            return outcome(tx, answer);
        } catch (RestClientResponseException e) {
            var problem = problem(e);
            var card = problem == null ? null : card(problem.brand(), problem.last4());
            if (e.getStatusCode().value() == 422 && problem != null && "token-unusable".equals(problem.code())) {
                return new Outcome.TokenUnusable(card);
            }
            log.warn("attempt {}: card-vault answered {} {}", tx.id(), e.getStatusCode().value(),
                    problem == null ? "" : problem.code());
            return new Outcome.NoAnswer(card);
        } catch (RuntimeException e) {
            log.warn("attempt {}: no answer from card-vault ({})", tx.id(), e.getClass().getSimpleName());
            return new Outcome.NoAnswer(null);
        }
    }

    private static Outcome outcome(Transaction tx, Answer answer) {
        var status = answer == null || answer.status() == null ? "nothing" : answer.status();
        return switch (status) {
            case "approved" -> new Outcome.Approved(card(answer.brand(), answer.last4()), answer.authCode(),
                    answer.cardErasedAfterMs());
            case "declined" -> new Outcome.Declined(card(answer.brand(), answer.last4()),
                    answer.declineCode() == null ? "card_declined" : answer.declineCode(), answer.cardErasedAfterMs());
            default -> {
                log.warn("attempt {}: card-vault's answer has no status we know", tx.id());
                yield new Outcome.NoAnswer(card(answer == null ? null : answer.brand(), answer == null ? null : answer.last4()));
            }
        };
    }

    private static Card card(String brand, String last4) {
        return last4 == null ? null : new Card(brand, last4);
    }

    /** The vault's ProblemDetail, or null: a proxy's plain-text 502 isn't one. */
    private static Problem problem(RestClientResponseException e) {
        try {
            return e.getResponseBodyAs(Problem.class);
        } catch (RuntimeException notTheVaults) {
            return null;
        }
    }
}
