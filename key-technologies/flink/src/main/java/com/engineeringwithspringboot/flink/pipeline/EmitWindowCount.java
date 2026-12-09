package com.engineeringwithspringboot.flink.pipeline;

import org.apache.flink.streaming.api.functions.windowing.ProcessWindowFunction;
import org.apache.flink.streaming.api.windowing.windows.TimeWindow;
import org.apache.flink.util.Collector;

/** Runs once when a window fires: labels the pre-aggregated count with its key and window. */
public class EmitWindowCount extends ProcessWindowFunction<Long, WindowCount, String, TimeWindow> {

    @Override
    public void process(String key, Context ctx, Iterable<Long> counts, Collector<WindowCount> out) {
        long count = counts.iterator().next();   // the aggregate's single result
        out.collect(new WindowCount(key, ctx.window().getStart(), ctx.window().getEnd(), count));
    }
}
