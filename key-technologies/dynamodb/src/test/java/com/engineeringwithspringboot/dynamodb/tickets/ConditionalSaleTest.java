package com.engineeringwithspringboot.dynamodb.tickets;

class ConditionalSaleTest extends TicketSalesContractTest {

    @Override
    protected String strategy() {
        return "conditional";
    }
}
