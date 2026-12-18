package com.engineeringwithspringboot.showcase.paymentsystem.payments.intents;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.idempotency.IdempotencyKey;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.idempotency.IdempotencyKeys;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Ids;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.NotFound;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Refused;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** A payment's life apart from its charges: created, read, canceled. Another merchant's is one that doesn't exist. */
@Service
public class Payments {

    private static final Logger log = LoggerFactory.getLogger(Payments.class);

    private final TransactionTemplate database;
    private final IdempotencyKeys keys;
    private final PaymentIntents intents;

    Payments(TransactionTemplate database, IdempotencyKeys keys, PaymentIntents intents) {
        this.database = database;
        this.keys = keys;
        this.intents = intents;
    }

    /** @param key null when the merchant sent none. With one used before: the intent it created, as it is now */
    public PaymentIntent create(String merchantId, long amount, String currency, String description, IdempotencyKey key) {
        var id = Ids.next("pi_");
        var created = database.execute(status -> {
            var claimed = key == null ? id : keys.claim(merchantId, key, id);
            if (claimed.equals(id)) {
                intents.create(id, merchantId, amount, currency, description);
            }
            return claimed;
        });
        if (created.equals(id)) {
            log.info("payment {} created by {}", id, merchantId);
        }
        return get(merchantId, created);
    }

    public PaymentIntent get(String merchantId, String id) {
        return intents.find(merchantId, id).orElseThrow(() -> new NotFound("no such payment"));
    }

    /** Canceling again answers the same. */
    public PaymentIntent cancel(String merchantId, String id) {
        var canceled = intents.cancel(merchantId, id);
        if (canceled.isPresent()) {
            log.info("payment {} canceled", id);
            return canceled.get();
        }
        var intent = get(merchantId, id);
        if (!intent.status().equals(PaymentIntent.CANCELED)) {
            throw new Refused(Refused.Code.PAYMENT_NOT_CANCELABLE, "this payment is " + intent.status())
                    .with("paymentStatus", intent.status());
        }
        return intent;
    }
}
