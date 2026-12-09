package com.engineeringwithspringboot.flink.fraud;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class RulesConnectTest extends RulesContractTest {

    @Override
    protected String strategy() {
        return "rules-connect";
    }
}
