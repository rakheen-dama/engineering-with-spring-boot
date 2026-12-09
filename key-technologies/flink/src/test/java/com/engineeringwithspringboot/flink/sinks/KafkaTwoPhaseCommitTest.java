package com.engineeringwithspringboot.flink.sinks;

class KafkaTwoPhaseCommitTest extends KafkaTransactionContractTest {

    @Override
    protected String strategy() {
        return "kafka-2pc";
    }
}
