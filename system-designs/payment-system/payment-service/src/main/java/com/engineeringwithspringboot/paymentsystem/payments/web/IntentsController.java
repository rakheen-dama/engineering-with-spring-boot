package com.engineeringwithspringboot.paymentsystem.payments.web;

import com.engineeringwithspringboot.paymentsystem.payments.Ids;
import com.engineeringwithspringboot.paymentsystem.payments.PaymentsProperties;
import com.engineeringwithspringboot.paymentsystem.payments.charge.ChargeFlow;
import com.engineeringwithspringboot.paymentsystem.payments.charge.IdempotencyKey;
import com.engineeringwithspringboot.paymentsystem.payments.charge.IdempotencyKeys;
import com.engineeringwithspringboot.paymentsystem.payments.charge.KeyInUse;
import com.engineeringwithspringboot.paymentsystem.payments.charge.PaymentMethod;
import com.engineeringwithspringboot.paymentsystem.payments.intent.Payments;
import com.engineeringwithspringboot.paymentsystem.payments.intent.Transaction;
import com.engineeringwithspringboot.paymentsystem.payments.notify.Notifier;
import com.engineeringwithspringboot.paymentsystem.payments.trace.TraceContexts;
import com.engineeringwithspringboot.paymentsystem.payments.web.Views.IntentView;
import com.engineeringwithspringboot.paymentsystem.payments.web.Views.TransactionView;
import java.util.Locale;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * The merchant API, behind the gateway, which authenticates the merchant and passes its id in {@code X-Merchant-Id}.
 * Bodies are read as text: an idempotency key is checked against a hash of exactly what was sent.
 */
@RestController
@RequestMapping("/v1/payment-intents")
class IntentsController {

    private final Payments payments;
    private final ChargeFlow charges;
    private final IdempotencyKeys keys;
    private final Notifier notifier;
    private final TraceContexts traces;
    private final TransactionTemplate transactions;
    private final JsonMapper json;
    private final boolean keysEnabled;
    private final String requestHashKey;

    IntentsController(Payments payments, ChargeFlow charges, IdempotencyKeys keys, Notifier notifier,
                      TraceContexts traces, TransactionTemplate transactions, JsonMapper json,
                      PaymentsProperties properties) {
        this.payments = payments;
        this.charges = charges;
        this.keys = keys;
        this.notifier = notifier;
        this.traces = traces;
        this.transactions = transactions;
        this.json = json;
        this.keysEnabled = properties.idempotency() == PaymentsProperties.Idempotency.KEY;
        this.requestHashKey = properties.requestHashKey();
    }

    record NewIntent(Long amount, String currency, String description) {
    }

    @PostMapping
    ResponseEntity<IntentView> create(@RequestHeader("X-Merchant-Id") String merchantId,
                                      @RequestHeader(value = "Idempotency-Key", required = false) String keyHeader,
                                      @RequestBody String body) {
        var request = json.readValue(body, NewIntent.class);
        if (request.amount() == null || request.amount() <= 0) {
            throw ApiException.invalid("amount must be a positive number of minor units");
        }
        if (request.currency() == null || !request.currency().matches("[A-Za-z]{3}")) {
            throw ApiException.invalid("currency must be a three-letter ISO code");
        }
        var key = key(keyHeader, "POST /v1/payment-intents", body);
        if (key != null) {
            var replay = replayIntent(merchantId, key);
            if (replay.isPresent()) {
                return replay.get();
            }
        }
        var id = Ids.next("pi_");
        var created = transactions.execute(status -> {
            if (key != null && !keys.claim(merchantId, key, id)) {
                status.setRollbackOnly();
                return null;
            }
            return payments.createIntent(id, merchantId, request.amount(),
                    request.currency().toLowerCase(Locale.ROOT), request.description());
        });
        if (created == null) {
            return replayIntent(merchantId, key).orElseThrow();
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(IntentView.of(created, java.util.List.of()));
    }

    @GetMapping("/{id}")
    IntentView get(@RequestHeader("X-Merchant-Id") String merchantId, @PathVariable String id) {
        var intent = payments.intent(merchantId, id).orElseThrow(() -> ApiException.notFound("payment intent " + id));
        return IntentView.of(intent, payments.transactions(id));
    }

    record CardBody(String number, Integer expMonth, Integer expYear, String cvc) {
        @Override
        public String toString() {
            return "CardBody[****]";
        }
    }

    record ChargeBody(String type, CardBody card, String paymentMethod) {
    }

    /**
     * Charges the intent, with a card-vault token ({@code paymentMethod}) or, from a merchant's server, the card
     * itself ({@code card}, episode 3's ❌). 201 with the transaction, whatever its outcome: a decline is a result,
     * not an error.
     */
    @PostMapping("/{id}/transactions")
    ResponseEntity<TransactionView> charge(@RequestHeader("X-Merchant-Id") String merchantId,
                                           @RequestHeader(value = "Idempotency-Key", required = false) String keyHeader,
                                           @PathVariable String id, @RequestBody String body) {
        var request = json.readValue(body, ChargeBody.class);
        if (request.type() != null && !"charge".equals(request.type())) {
            throw ApiException.invalid("only charges are supported");
        }
        PaymentMethod method;
        if (request.paymentMethod() != null && request.card() == null) {
            method = new PaymentMethod.Token(request.paymentMethod());
        } else if (request.card() != null && request.paymentMethod() == null) {
            var c = request.card();
            method = new PaymentMethod.Card(c.number(), c.expMonth() == null ? 0 : c.expMonth(),
                    c.expYear() == null ? 0 : c.expYear(), c.cvc());
        } else {
            throw ApiException.invalid("give either paymentMethod (a token) or card");
        }
        var key = key(keyHeader, "POST /v1/payment-intents/" + id + "/transactions", body);
        if (key != null) {
            var replay = replayTransaction(merchantId, key);
            if (replay.isPresent()) {
                return replay.get();
            }
        }
        Transaction tx;
        try {
            tx = charges.charge(merchantId, id, method, key, traces.current());
        } catch (KeyInUse e) {
            return replayTransaction(merchantId, key).orElseThrow();
        }
        payments.intent(id).ifPresent(notifier::changed);
        return ResponseEntity.status(HttpStatus.CREATED).body(TransactionView.of(tx));
    }

    private IdempotencyKey key(String header, String request, String body) {
        if (!keysEnabled || header == null || header.isBlank()) {
            return null;
        }
        return new IdempotencyKey(header, Ids.hmacSha256(requestHashKey, request + "\n" + body));
    }

    private Optional<ResponseEntity<IntentView>> replayIntent(String merchantId, IdempotencyKey key) {
        return stored(merchantId, key).map(resourceId -> {
            var intent = payments.intent(merchantId, resourceId).orElseThrow();
            return ResponseEntity.status(HttpStatus.CREATED).body(IntentView.of(intent, payments.transactions(resourceId)));
        });
    }

    /**
     * A retry of a charge we have seen: answered with the transaction as it is now. While it is still pending (the
     * first request hasn't finished), 409: the merchant should retry later, as Stripe answers a concurrent retry.
     */
    private Optional<ResponseEntity<TransactionView>> replayTransaction(String merchantId, IdempotencyKey key) {
        return stored(merchantId, key).map(resourceId -> {
            var tx = payments.transaction(resourceId).orElseThrow();
            if (Transaction.PENDING.equals(tx.status())) {
                throw ApiException.conflict("idempotency_key_in_use", "a request with this key is still in progress");
            }
            return ResponseEntity.status(HttpStatus.CREATED).body(TransactionView.of(tx));
        });
    }

    private Optional<String> stored(String merchantId, IdempotencyKey key) {
        return keys.find(merchantId, key.key()).map(stored -> {
            if (!stored.requestHash().equals(key.requestHash())) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "idempotency_key_reused",
                        "this idempotency key was used with a different request");
            }
            return stored.resourceId();
        });
    }
}
