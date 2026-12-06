package com.engineeringwithspringboot.multistep.temporal;

import com.engineeringwithspringboot.multistep.order.OrderStatus;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Activities that only write down that they ran, for tests that exercise the workflow logic alone. */
class RecordingActivities implements OrderActivities {

    final List<String> calls = new CopyOnWriteArrayList<>();

    @Override public void charge(long orderId) { calls.add("charge"); }
    @Override public void screenForFraud(long orderId) { calls.add("screenForFraud"); }
    @Override public void reserve(long orderId) { calls.add("reserve"); }
    @Override public void createLabel(long orderId) { calls.add("createLabel"); }
    @Override public void sendConfirmation(long orderId) { calls.add("sendConfirmation"); }
    @Override public void refund(long orderId) { calls.add("refund"); }
    @Override public void release(long orderId) { calls.add("release"); }
    @Override public void voidLabel(long orderId) { calls.add("voidLabel"); }
    @Override public void creditLoyalty(long orderId) { calls.add("creditLoyalty"); }
    @Override public void markAwaitingPick(long orderId) { calls.add("markAwaitingPick"); }
    @Override public void finish(long orderId, OrderStatus status) { calls.add("finish:" + status); }
}
