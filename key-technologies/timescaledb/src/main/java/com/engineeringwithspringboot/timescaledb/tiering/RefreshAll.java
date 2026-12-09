package com.engineeringwithspringboot.timescaledb.tiering;

import com.engineeringwithspringboot.timescaledb.db.Rollups;
import java.time.OffsetDateTime;
import org.springframework.stereotype.Component;

/**
 * ❌ Refreshes the whole range, like a refresh policy whose start offset is NULL or longer than the raw
 * retention. A refresh recomputes its window from the raw rows below, and for the expired days there are none:
 * their hourly buckets are recomputed as empty and deleted. The rollup outlives nothing.
 */
@Component("refresh-all")
class RefreshAll implements RollupRefresh {

    private final Rollups rollups;

    RefreshAll(Rollups rollups) {
        this.rollups = rollups;
    }

    @Override
    public void refresh(OffsetDateTime rawKeptFrom) {
        rollups.refresh("cpu_tier_1h", null, null);
    }
}
