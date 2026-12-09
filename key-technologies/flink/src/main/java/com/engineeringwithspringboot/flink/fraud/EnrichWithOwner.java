package com.engineeringwithspringboot.flink.fraud;

import org.apache.flink.api.common.functions.OpenContext;
import org.apache.flink.api.common.state.ValueState;
import org.apache.flink.api.common.state.ValueStateDescriptor;
import org.apache.flink.streaming.api.functions.co.KeyedCoProcessFunction;
import org.apache.flink.util.Collector;

/**
 * Joins two streams keyed by account: transactions, and the accounts topic. The owner is kept in
 * keyed state; each transaction leaves at once with the owner known so far ("unknown" if its account
 * has not arrived). It never waits: a held-back transaction would come out later with the account
 * record's timestamp, behind the watermark, and the windows would drop it.
 */
class EnrichWithOwner extends KeyedCoProcessFunction<String, Transaction, Account, Payment> {

    private transient ValueState<String> owner;

    @Override
    public void open(OpenContext openContext) {
        owner = getRuntimeContext().getState(new ValueStateDescriptor<>("owner", String.class));
    }

    @Override
    public void processElement1(Transaction tx, Context ctx, Collector<Payment> out) throws Exception {
        out.collect(Payment.of(tx, owner.value() == null ? "unknown" : owner.value()));
    }

    @Override
    public void processElement2(Account account, Context ctx, Collector<Payment> out) throws Exception {
        owner.update(account.owner());
    }
}
