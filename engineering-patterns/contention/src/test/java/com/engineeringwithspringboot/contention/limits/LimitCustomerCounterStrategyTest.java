package com.engineeringwithspringboot.contention.limits;

class LimitCustomerCounterStrategyTest extends TicketLimitContractTest {

    @Override
    protected String strategy() {
        return "limit-customer-counter";
    }
}
