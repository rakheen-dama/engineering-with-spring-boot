package com.engineeringwithspringboot.datamodeling.keys;

class SurrogateKeyTest extends KeyContractTest {

    @Override
    protected String strategy() {
        return "surrogate-key";
    }
}
