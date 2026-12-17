package com.engineeringwithspringboot.topk.counter.store;

import com.engineeringwithspringboot.topk.counter.consume.Deltas;
import com.engineeringwithspringboot.topk.counter.window.Bounds;
import com.engineeringwithspringboot.topk.counter.window.Window;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * ❌ Episode 9: no sliding window at all; "the last 60 minutes" answers with the last full clock hour. At 10:06 it
 * shows 09:00-10:00: a video taking off since 10:00 isn't there, and one that peaked at 09:01 still is.
 */
public final class TumblingRollingHour implements RollingHour {

    private final WindowLayout layout;

    public TumblingRollingHour(WindowLayout layout) {
        this.layout = layout;
    }

    @Override
    public int write(JdbcClient db, Deltas deltas) {
        return 0;
    }

    @Override
    public Query top(Bounds rolling, int k) {
        return layout.top(Window.HOUR, Window.HOUR.bounds(rolling.end()), k);
    }
}
