package com.engineeringwithspringboot.multistep.steps;

import static com.engineeringwithspringboot.multistep.support.FailureInjector.Moment.SIDE_EFFECT_DONE;

import com.engineeringwithspringboot.multistep.external.EmailProvider;
import com.engineeringwithspringboot.multistep.external.Inventory;
import com.engineeringwithspringboot.multistep.external.PaymentGateway;
import com.engineeringwithspringboot.multistep.external.Shipping;
import com.engineeringwithspringboot.multistep.order.Order;
import com.engineeringwithspringboot.multistep.order.Step;
import com.engineeringwithspringboot.multistep.support.FailureInjector;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Episode 3: every step is safe to run again, so recovery can retry a step it isn't
 * sure finished. Attempts are at-least-once; the <em>effect</em> is exactly once.
 *
 * <ul>
 *   <li>Services that accept an idempotency key get a stable one per order and step.
 *       The second call with the same key is answered from the first.</li>
 *   <li>The email provider has no keys, so we keep our own record: IN_PROGRESS
 *       before sending, COMPLETED after. A retry that finds IN_PROGRESS asks the
 *       provider's log what happened instead of sending blindly.</li>
 * </ul>
 */
@Component
public class IdempotentSteps implements OrderSteps {

    private final PaymentGateway gateway;
    private final Inventory inventory;
    private final Shipping shipping;
    private final EmailProvider email;
    private final FailureInjector failures;
    private final JdbcClient jdbc;

    public IdempotentSteps(PaymentGateway gateway, Inventory inventory, Shipping shipping,
                           EmailProvider email, FailureInjector failures, JdbcClient jdbc) {
        this.gateway = gateway;
        this.inventory = inventory;
        this.shipping = shipping;
        this.email = email;
        this.failures = failures;
        this.jdbc = jdbc;
    }

    @Override
    public void perform(Order order, Step step) {
        long id = order.id();
        switch (step) {
            case CHARGE -> gateway.charge(id, order.amountCents(), key(id, "charge"));
            case RESERVE -> inventory.reserve(id, order.sku(), order.quantity(), key(id, "reserve"));
            case LABEL -> shipping.createLabel(id, key(id, "label"));
            case EMAIL -> sendConfirmationOnce(id);
            case PICK, DONE -> throw new IllegalArgumentException(step + " is not a call to another system");
        }
        if (step != Step.EMAIL) {
            failures.maybeCrash(id, step.action(), SIDE_EFFECT_DONE);
        }
    }

    /** Episode 4: the compensating action for a step. Each one is safe to repeat too. */
    public void undo(Order order, Step step) {
        long id = order.id();
        switch (step) {
            case CHARGE -> gateway.refund(id, order.amountCents(), key(id, "refund"));
            case RESERVE -> inventory.release(id);
            case LABEL -> shipping.voidLabels(id);
            case PICK, EMAIL, DONE -> throw new IllegalArgumentException(step + " has nothing to undo");
        }
        failures.maybeCrash(id, step.undoAction(), SIDE_EFFECT_DONE);
    }

    private void sendConfirmationOnce(long orderId) {
        // Write down "about to send" BEFORE sending, so a crash leaves a trace.
        boolean firstAttempt = jdbc.sql("""
                        insert into email_sends (order_id, kind, status) values (:id, 'CONFIRMATION', 'IN_PROGRESS')
                        on conflict (order_id, kind) do nothing
                        """)
                .param("id", orderId)
                .update() == 1;

        if (!firstAttempt) {
            boolean completed = jdbc.sql("select status = 'COMPLETED' from email_sends where order_id = :id and kind = 'CONFIRMATION'")
                    .param("id", orderId)
                    .query(Boolean.class)
                    .single();
            if (completed) {
                return;                                     // sent, and we know it
            }
            // IN_PROGRESS: an earlier attempt died around the send. Ask the provider, don't guess.
            if (email.wasSent(orderId, EmailProvider.CONFIRMATION)) {
                markSent(orderId);
                return;
            }
        }
        email.send(orderId, EmailProvider.CONFIRMATION);
        failures.maybeCrash(orderId, Step.EMAIL.action(), SIDE_EFFECT_DONE);   // the gray zone
        markSent(orderId);
    }

    private void markSent(long orderId) {
        jdbc.sql("update email_sends set status = 'COMPLETED' where order_id = :id and kind = 'CONFIRMATION'")
                .param("id", orderId)
                .update();
    }

    /** Same order, same step: same key, however many times we retry. */
    private static String key(long orderId, String step) {
        return "order:%d:%s".formatted(orderId, step);
    }
}
