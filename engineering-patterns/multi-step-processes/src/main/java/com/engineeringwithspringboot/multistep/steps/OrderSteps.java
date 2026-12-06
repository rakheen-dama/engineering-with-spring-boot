package com.engineeringwithspringboot.multistep.steps;

import com.engineeringwithspringboot.multistep.order.Order;
import com.engineeringwithspringboot.multistep.order.Step;

/** How one forward step talks to the outside world. */
public interface OrderSteps {

    /** Runs CHARGE, RESERVE, LABEL or EMAIL for the order. */
    void perform(Order order, Step step);
}
