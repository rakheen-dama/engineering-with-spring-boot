package com.engineeringwithspringboot.flink.scaling;

import com.engineeringwithspringboot.flink.clicks.Click;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import com.engineeringwithspringboot.flink.pipeline.Clicks;
import com.engineeringwithspringboot.flink.pipeline.CountClicks;
import com.engineeringwithspringboot.flink.pipeline.EmitWindowCount;
import com.engineeringwithspringboot.flink.pipeline.JobContext;
import com.engineeringwithspringboot.flink.pipeline.WindowCount;
import com.engineeringwithspringboot.flink.pipeline.WindowCounts;
import java.time.Duration;
import org.apache.flink.api.common.functions.ReduceFunction;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.windowing.assigners.TumblingEventTimeWindows;
import org.springframework.stereotype.Component;

/**
 * ✅ Episode 8: two-stage aggregation. Stage one keys by ad plus a salt (0-15, from the click id), so
 * a hot ad's clicks spread over many subtasks, each counting a slice. Stage two keys by ad alone and
 * adds the at most 16 partial counts per window: little data, so the hot key no longer matters.
 * (The same idea as scaling-writes' hot-split and redis' hot-copies.)
 */
@Component("salted")
class SaltedCount implements ClickJob {

    static final int SALTS = 16;

    @Override
    public void define(StreamExecutionEnvironment env, JobContext ctx) {
        Clicks.from(env, ctx, Clicks.boundedOutOfOrder(Duration.ofSeconds(10)))
                .keyBy(click -> click.adId() + "#" + Math.floorMod(click.clickId().hashCode(), SALTS))
                .window(TumblingEventTimeWindows.of(ctx.window()))
                .aggregate(new CountClicks(), new EmitWindowCount())
                .name("count per ad").uid("count-per-ad-salted")
                .map(partial -> new WindowCount(adOf(partial.key()), partial.windowStart(), partial.windowEnd(),
                        partial.clicks()))
                .keyBy(WindowCount::key)
                .window(TumblingEventTimeWindows.of(ctx.window()))
                .reduce(sumClicks())
                .name("sum per ad").uid("sum-per-ad")
                .sinkTo(WindowCounts.upsert(ctx)).name("postgres").uid("postgres");
    }

    private static String adOf(String saltedKey) {
        return saltedKey.substring(0, saltedKey.lastIndexOf('#'));
    }

    private static ReduceFunction<WindowCount> sumClicks() {
        return (a, b) -> new WindowCount(a.key(), a.windowStart(), a.windowEnd(), a.clicks() + b.clicks());
    }
}
