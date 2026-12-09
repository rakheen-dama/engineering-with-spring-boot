package com.engineeringwithspringboot.timescaledb.freshness;

import org.springframework.stereotype.Component;

/**
 * ❌ {@code materialized_only = true} (the default since 2.13): the chart shows what the last refresh computed. The
 * minutes since then are missing until the refresh policy's next run, the way a denormalized copy goes stale.
 */
@Component("materialized-only")
class MaterializedOnly implements LiveDashboard {

    @Override
    public String view() {
        return "cpu_live_1m_materialized";
    }
}
