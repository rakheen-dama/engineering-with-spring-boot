package com.engineeringwithspringboot.multistep.steps;

import static com.engineeringwithspringboot.multistep.support.FailureInjector.Moment.SIDE_EFFECT_DONE;

import com.engineeringwithspringboot.multistep.external.EmailProvider;
import com.engineeringwithspringboot.multistep.external.Inventory;
import com.engineeringwithspringboot.multistep.external.PaymentGateway;
import com.engineeringwithspringboot.multistep.external.Shipping;
import com.engineeringwithspringboot.multistep.order.Order;
import com.engineeringwithspringboot.multistep.order.Step;
import com.engineeringwithspringboot.multistep.support.FailureInjector;
import org.springframework.stereotype.Component;

/**
 * Episodes 1-2: each step just calls the service. Run a step twice and the
 * customer is charged twice, gets two emails, and so on.
 */
@Component
public class UnkeyedSteps implements OrderSteps {

    private final PaymentGateway gateway;
    private final Inventory inventory;
    private final Shipping shipping;
    private final EmailProvider email;
    private final FailureInjector failures;

    public UnkeyedSteps(PaymentGateway gateway, Inventory inventory, Shipping shipping,
                        EmailProvider email, FailureInjector failures) {
        this.gateway = gateway;
        this.inventory = inventory;
        this.shipping = shipping;
        this.email = email;
        this.failures = failures;
    }

    @Override
    public void perform(Order order, Step step) {
        switch (step) {
            case CHARGE -> gateway.charge(order.id(), order.amountCents(), null);
            case RESERVE -> inventory.reserve(order.id(), order.sku(), order.quantity(), null);
            case LABEL -> shipping.createLabel(order.id(), null);
            case EMAIL -> email.send(order.id(), EmailProvider.CONFIRMATION);
            case PICK, DONE -> throw new IllegalArgumentException(step + " is not a call to another system");
        }
        failures.maybeCrash(order.id(), step.action(), SIDE_EFFECT_DONE);
    }
}
