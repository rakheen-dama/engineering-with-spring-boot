package com.engineeringwithspringboot.webhooks.systemtests.ep09;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.webhooks.systemtests.support.Service;
import com.engineeringwithspringboot.webhooks.systemtests.support.SystemTest;
import com.engineeringwithspringboot.webhooks.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Episode 9: someone who captured one genuine webhook can't make the customer act on it again, and can't change
 * it. The customer checks the signature, rejects timestamps older than its tolerance and remembers webhook-ids
 * for a window as long as the tolerance (both 2 s here, minutes in real life).
 * {@code delivery.signing}: {@code body-hmac} ❌ | {@code standard-webhooks}.
 */
abstract class SigningContract extends SystemTest {

    protected abstract String signing();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.DELIVERY, "delivery.signing", signing())
                .set(Service.RECEIVER, "receiver.tolerance", "2s")
                .set(Service.RECEIVER, "receiver.dedupe-window", "2s");
    }

    record Captured(String hook, String account, Map<String, String> headers, String body) {
    }

    @Test
    void aCapturedWebhookSentAgainUnderANewIdIsRejected() {
        var captured = capturePayment("fresh-id");
        var headers = new LinkedHashMap<>(captured.headers());
        headers.put("webhook-id", "evt_" + UUID.randomUUID());

        customer.send(captured.hook(), headers, captured.body());

        assertThat(customer.revenueCents(captured.account())).as("revenue after the replay").isEqualTo(500);
    }

    @Test
    void aCapturedWebhookSentAgainLaterIsRejected() throws InterruptedException {
        var captured = capturePayment("later");
        Thread.sleep(3000);   // past the tolerance, and past the duplicate check's memory

        customer.send(captured.hook(), captured.headers(), captured.body());

        assertThat(customer.revenueCents(captured.account())).as("revenue after the replay").isEqualTo(500);
    }

    @Test
    void aChangedBodyIsRejected() {
        var captured = capturePayment("tampered");
        var body = captured.body().replace("\"amountCents\":500", "\"amountCents\":50000");
        assertThat(body).as("the forged body").isNotEqualTo(captured.body());

        customer.send(captured.hook(), captured.headers(), body);

        assertThat(customer.revenueCents(captured.account())).as("revenue after the forgery").isEqualTo(500);
    }

    /** A genuine order.paid for 500, delivered and booked; returns the request as it was seen on the wire. */
    private Captured capturePayment(String hook) {
        var account = newAccount();
        activeEndpoint(account, hook, PAID);
        var order = api.createOrder(account, 500);
        api.pay(account, order);
        var paid = await().atMost(Duration.ofSeconds(15)).until(
                () -> customer.applied(hook), applied -> applied.size() == 1).getFirst();
        assertThat(customer.revenueCents(account)).isEqualTo(500);
        var headers = new LinkedHashMap<String, String>();
        paid.get("headers").properties().forEach(e -> headers.put(e.getKey(), e.getValue().asString()));
        return new Captured(hook, account, headers, paid.get("body").asString());
    }
}
