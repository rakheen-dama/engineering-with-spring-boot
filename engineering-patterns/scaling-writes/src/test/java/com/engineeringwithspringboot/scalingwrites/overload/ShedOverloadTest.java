package com.engineeringwithspringboot.scalingwrites.overload;

import com.engineeringwithspringboot.scalingwrites.kafka.Topics;

class ShedOverloadTest extends OverloadContractTest {

    @Override
    protected String strategyKey() {
        return "shed";
    }

    @Override
    protected String topic() {
        return Topics.SHED;
    }
}
