package com.engineeringwithspringboot.paymentsystem.payments.notify;

import com.engineeringwithspringboot.paymentsystem.payments.Http;
import com.engineeringwithspringboot.paymentsystem.payments.PaymentsProperties;
import com.engineeringwithspringboot.paymentsystem.payments.intent.PaymentIntent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;

/**
 * ❌ Tells the merchant from inside the charge request: webhook-service is asked to deliver now, once. The charge's
 * response waits for the merchant's server; and when that server is down the notification is logged and lost,
 * because nothing remembers that it still has to be sent.
 */
public class InRequestNotifier implements Notifier {

    private static final Logger log = LoggerFactory.getLogger(InRequestNotifier.class);

    private final RestClient webhooks;

    public InRequestNotifier(RestClient.Builder builder, PaymentsProperties properties) {
        this.webhooks = Http.client(builder, properties.webhooks().url(), properties.webhooks().timeout());
    }

    record Notification(String merchantId, PaymentIntent paymentIntent) {
    }

    @Override
    public void changed(PaymentIntent intent) {
        try {
            webhooks.post().uri("/internal/deliver-now").body(new Notification(intent.merchantId(), intent))
                    .retrieve().toBodilessEntity();
        } catch (RuntimeException e) {
            log.warn("could not notify merchant {} about {} ({}): dropped", intent.merchantId(), intent.id(), e.toString());
        }
    }
}
