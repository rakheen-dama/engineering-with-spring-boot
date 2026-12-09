package com.engineeringwithspringboot.timescaledb.freshness;

import org.springframework.stereotype.Component;

/**
 * {@code materialized_only = false}: the view is the materialized buckets before the watermark (the end of the last
 * refresh) UNION ALL the raw rows after it, aggregated at query time. Only the tail is read raw.
 */
@Component("real-time")
class RealTime implements LiveDashboard {

    @Override
    public String view() {
        return "cpu_live_1m_realtime";
    }
}
