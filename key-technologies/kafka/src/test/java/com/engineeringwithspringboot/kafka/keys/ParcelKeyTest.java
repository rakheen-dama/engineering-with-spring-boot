package com.engineeringwithspringboot.kafka.keys;

class ParcelKeyTest extends KeyChoiceContractTest {

    @Override
    protected String strategy() {
        return "parcel-key";
    }
}
