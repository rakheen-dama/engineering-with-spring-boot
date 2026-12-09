package com.engineeringwithspringboot.flink.fraud;

class RulesBroadcastTest extends RulesContractTest {

    @Override
    protected String strategy() {
        return "rules-broadcast";
    }
}
