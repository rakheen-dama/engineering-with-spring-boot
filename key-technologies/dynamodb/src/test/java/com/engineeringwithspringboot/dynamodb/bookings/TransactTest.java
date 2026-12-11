package com.engineeringwithspringboot.dynamodb.bookings;

class TransactTest extends BookingsContractTest {

    @Override
    protected String strategy() {
        return "transact";
    }
}
