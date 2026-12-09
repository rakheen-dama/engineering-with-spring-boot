package com.engineeringwithspringboot.temporal.address;

class UpdateAddressTest extends AddressChangeContractTest {

    @Override
    String strategy() {
        return "update-address";
    }
}
