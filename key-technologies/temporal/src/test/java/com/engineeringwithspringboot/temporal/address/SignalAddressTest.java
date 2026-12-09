package com.engineeringwithspringboot.temporal.address;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class SignalAddressTest extends AddressChangeContractTest {

    @Override
    String strategy() {
        return "signal-address";
    }
}
