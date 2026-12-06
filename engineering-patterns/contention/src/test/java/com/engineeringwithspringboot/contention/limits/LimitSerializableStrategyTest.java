package com.engineeringwithspringboot.contention.limits;

class LimitSerializableStrategyTest extends TicketLimitContractTest {

    @Override
    protected String strategy() {
        return "limit-serializable";
    }
}
