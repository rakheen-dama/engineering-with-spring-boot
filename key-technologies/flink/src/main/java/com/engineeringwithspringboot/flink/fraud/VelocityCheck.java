package com.engineeringwithspringboot.flink.fraud;

import java.util.ArrayList;
import java.util.Comparator;
import org.apache.flink.streaming.api.functions.windowing.ProcessWindowFunction;
import org.apache.flink.streaming.api.windowing.windows.TimeWindow;
import org.apache.flink.util.Collector;

/**
 * Three or more payments over $1000 on one account within the window. The window only ever holds
 * large payments (filtered before it), so buffering them is cheap here, unlike episode 5.
 */
class VelocityCheck extends ProcessWindowFunction<Payment, Alert, String, TimeWindow> {

    static final int LARGE_PAYMENTS = 3;

    @Override
    public void process(String account, Context ctx, Iterable<Payment> payments, Collector<Alert> out) {
        var large = new ArrayList<Payment>();
        payments.forEach(large::add);
        if (large.size() < LARGE_PAYMENTS) return;
        large.sort(Comparator.comparingLong(Payment::eventTime));
        var first = large.getFirst();
        // Overlapping windows see the same burst, or parts of it: the id is the account's, so the
        // dedup step passes one velocity alert per account per hour.
        out.collect(new Alert("velocity:" + account, "velocity", account, first.owner(), first.eventTime()));
    }
}
