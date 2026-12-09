package com.engineeringwithspringboot.temporal.address;

/** What the customer is told after asking to change the delivery address. */
public sealed interface AddressChange {

    record Accepted(String address) implements AddressChange {
    }

    record Rejected(String reason) implements AddressChange {
    }
}
