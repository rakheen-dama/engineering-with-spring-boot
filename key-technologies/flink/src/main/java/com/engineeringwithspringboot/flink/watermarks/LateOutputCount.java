package com.engineeringwithspringboot.flink.watermarks;

import com.engineeringwithspringboot.flink.clicks.Click;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import com.engineeringwithspringboot.flink.pipeline.Clicks;
import com.engineeringwithspringboot.flink.pipeline.CountClicks;
import com.engineeringwithspringboot.flink.pipeline.EmitWindowCount;
import com.engineeringwithspringboot.flink.pipeline.JobContext;
import com.engineeringwithspringboot.flink.pipeline.PostgresSink;
import com.engineeringwithspringboot.flink.pipeline.WindowCounts;
import java.sql.Timestamp;
import java.time.Duration;
import org.apache.flink.api.common.typeinfo.TypeInformation;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.windowing.assigners.TumblingEventTimeWindows;
import org.apache.flink.util.OutputTag;
import org.springframework.stereotype.Component;

/**
 * ✅ Episode 4: bounded watermarks, plus two nets for stragglers. Within one minute after a window
 * closed, a late click updates it (allowed lateness: the window fires again and the upsert replaces
 * the count). Later than that, the click goes to a side output and into {@code late_clicks}, the
 * input for an offline correction pass. Nothing is dropped silently.
 */
@Component("bounded-late-output")
class LateOutputCount implements ClickJob {

    static final OutputTag<Click> LATE = new OutputTag<>("late-clicks", TypeInformation.of(Click.class));

    @Override
    public void define(StreamExecutionEnvironment env, JobContext ctx) {
        var counts = Clicks.from(env, ctx, Clicks.boundedOutOfOrder(Duration.ofSeconds(10)))
                .keyBy(Click::userId)
                .window(TumblingEventTimeWindows.of(ctx.window()))
                .allowedLateness(Duration.ofMinutes(1))
                .sideOutputLateData(LATE)
                .aggregate(new CountClicks(), new EmitWindowCount())
                .name("count per user").uid("count-per-user");
        counts.sinkTo(WindowCounts.upsert(ctx)).name("postgres").uid("postgres");
        counts.getSideOutput(LATE).sinkTo(lateClicks(ctx)).name("late clicks").uid("late-clicks");
    }

    private static PostgresSink<Click> lateClicks(JobContext ctx) {
        var runId = ctx.runId();
        return new PostgresSink<>(ctx.database(), """
                insert into late_clicks (run_id, click_id, user_id, event_time) values (?, ?, ?, ?)
                on conflict do nothing""",
                (st, click) -> {
                    st.setString(1, runId);
                    st.setString(2, click.clickId());
                    st.setString(3, click.userId());
                    st.setTimestamp(4, new Timestamp(click.eventTime()));
                });
    }
}
