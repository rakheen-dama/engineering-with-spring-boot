package com.engineeringwithspringboot.paymentsystem.payments.charge;

import com.engineeringwithspringboot.paymentsystem.payments.PaymentsProperties;
import com.engineeringwithspringboot.paymentsystem.payments.intent.Transaction;
import com.engineeringwithspringboot.paymentsystem.payments.Http;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;

/**
 * card-vault's internal API: authorize a transaction (with a token, or with the card itself), and reverse one.
 * Every call has a timeout ({@code payments.vault.timeout}) and none is retried: a charge whose answer is lost is not
 * safe to send again blindly, so it is left to the timeout policy (episode 7).
 */
@Component
public class VaultClient {

    private static final Logger log = LoggerFactory.getLogger(VaultClient.class);

    private final RestClient rest;

    VaultClient(RestClient.Builder builder, PaymentsProperties properties) {
        this.rest = Http.client(builder, properties.vault().url(), properties.vault().timeout());
    }

    record CardDetails(String number, int expMonth, int expYear, String cvc) {
        @Override
        public String toString() {
            return "CardDetails[****]";
        }
    }

    record AuthorizeRequest(String reference, String order, String merchantId, long amount, String currency,
                            String token, CardDetails card) {
    }

    record AuthorizeResponse(String status, String token, String last4, String authCode, String declineCode) {
    }

    public Outcome authorize(Transaction tx, PaymentMethod method) {
        var request = switch (method) {
            case PaymentMethod.Token t -> new AuthorizeRequest(tx.id(), tx.paymentIntentId(), tx.merchantId(),
                    tx.amount(), tx.currency(), t.id(), null);
            case PaymentMethod.Card c -> new AuthorizeRequest(tx.id(), tx.paymentIntentId(), tx.merchantId(),
                    tx.amount(), tx.currency(), null, new CardDetails(c.number(), c.expMonth(), c.expYear(), c.cvc()));
        };
        try {
            var response = rest.post().uri("/internal/authorize").body(request).retrieve().body(AuthorizeResponse.class);
            return "approved".equals(response.status())
                    ? new Outcome.Approved(response.token(), response.last4(), response.authCode())
                    : new Outcome.Failed(response.token(), response.last4(), response.declineCode(), "network");
        } catch (HttpStatusCodeException e) {
            var body = body(e);
            if (e.getStatusCode().is4xxClientError()) {      // a bad token or card: the network never saw it
                return new Outcome.Failed(body == null ? null : body.token(), body == null ? null : body.last4(),
                        body == null || body.declineCode() == null ? "invalid_payment_method" : body.declineCode(),
                        "vault");
            }
            // 504: card-vault got no answer from the network. Any other 5xx: we can't tell how far it got.
            return new Outcome.NoAnswer(body == null ? null : body.token(), body == null ? null : body.last4(),
                    "vault " + e.getStatusCode().value());
        } catch (RuntimeException e) {                       // our own timeout, or the connection broke
            log.warn("no answer from card-vault for {}: {}", tx.id(), e.toString());
            return new Outcome.NoAnswer(null, null, e.getClass().getSimpleName());
        }
    }

    /**
     * The vault's JSON body of an error response, or null: a body that isn't the vault's (a proxy's plain-text 502)
     * would make Spring throw while decoding, and the charge would end with no outcome to record.
     */
    private static AuthorizeResponse body(HttpStatusCodeException e) {
        try {
            return e.getResponseBodyAs(AuthorizeResponse.class);
        } catch (RuntimeException notTheVaultsJson) {
            return null;
        }
    }

    record ReversalRequest(String reference) {
    }

    /** True when no money is held for the transaction any more: reversed now, or never authorized at all. */
    public boolean reverse(Transaction tx) {
        try {
            rest.post().uri("/internal/reversals").body(new ReversalRequest(tx.id())).retrieve().toBodilessEntity();
            return true;
        } catch (HttpStatusCodeException e) {
            return e.getStatusCode().isSameCodeAs(HttpStatusCode.valueOf(404));
        } catch (RuntimeException e) {
            log.warn("reversal of {} got no answer: {}", tx.id(), e.toString());
            return false;
        }
    }
}
