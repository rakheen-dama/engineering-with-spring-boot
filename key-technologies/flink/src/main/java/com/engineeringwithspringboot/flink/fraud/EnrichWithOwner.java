package com.engineeringwithspringboot.flink.fraud;

import org.apache.flink.api.common.functions.OpenContext;
import org.apache.flink.api.common.state.ListState;
import org.apache.flink.api.common.state.ListStateDescriptor;
import org.apache.flink.api.common.state.ValueState;
import org.apache.flink.api.common.state.ValueStateDescriptor;
import org.apache.flink.streaming.api.functions.co.KeyedCoProcessFunction;
import org.apache.flink.util.Collector;

/**
 * Joins two streams keyed by account: transactions, and the accounts topic. Nothing orders one topic
 * against another, so a transaction may arrive before its account: it waits in state until it does.
 */
class EnrichWithOwner extends KeyedCoProcessFunction<String, Transaction, Account, Payment> {

    private transient ValueState<String> owner;
    private transient ListState<Transaction> waiting;

    @Override
    public void open(OpenContext openContext) {
        owner = getRuntimeContext().getState(new ValueStateDescriptor<>("owner", String.class));
        waiting = getRuntimeContext().getListState(new ListStateDescriptor<>("waiting", Transaction.class));
    }

    @Override
    public void processElement1(Transaction tx, Context ctx, Collector<Payment> out) throws Exception {
        if (owner.value() == null) waiting.add(tx);
        else out.collect(Payment.of(tx, owner.value()));
    }

    @Override
    public void processElement2(Account account, Context ctx, Collector<Payment> out) throws Exception {
        owner.update(account.owner());
        for (var tx : waiting.get()) out.collect(Payment.of(tx, account.owner()));
        waiting.clear();
    }
}
