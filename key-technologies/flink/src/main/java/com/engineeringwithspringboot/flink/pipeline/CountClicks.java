package com.engineeringwithspringboot.flink.pipeline;

import com.engineeringwithspringboot.flink.clicks.Click;
import org.apache.flink.api.common.functions.AggregateFunction;

/** Incremental count: the window keeps one number per key, not the clicks themselves. */
public class CountClicks implements AggregateFunction<Click, Long, Long> {

    @Override
    public Long createAccumulator() {
        return 0L;
    }

    @Override
    public Long add(Click click, Long count) {
        return count + 1;
    }

    @Override
    public Long getResult(Long count) {
        return count;
    }

    @Override
    public Long merge(Long a, Long b) {
        return a + b;
    }
}
