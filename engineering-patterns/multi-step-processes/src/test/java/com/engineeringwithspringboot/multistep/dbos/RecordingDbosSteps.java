package com.engineeringwithspringboot.multistep.dbos;

import com.engineeringwithspringboot.multistep.order.OrderStatus;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Steps that only write down that they ran. */
class RecordingDbosSteps implements DbosOrderSteps {

    final List<String> calls = new CopyOnWriteArrayList<>();

    @Override public boolean charge(long orderId) { return record("charge"); }
    @Override public boolean screenForFraud(long orderId) { return record("screenForFraud"); }
    @Override public boolean reserve(long orderId) { return record("reserve"); }
    @Override public boolean createLabel(long orderId) { return record("createLabel"); }
    @Override public boolean sendConfirmation(long orderId) { return record("sendConfirmation"); }
    @Override public void refund(long orderId) { record("refund"); }
    @Override public void release(long orderId) { record("release"); }
    @Override public void voidLabel(long orderId) { record("voidLabel"); }
    @Override public void markAwaitingPick(long orderId) { record("markAwaitingPick"); }
    @Override public void finish(long orderId, OrderStatus status) { record("finish:" + status); }

    private boolean record(String call) {
        calls.add(call);
        return true;
    }
}
