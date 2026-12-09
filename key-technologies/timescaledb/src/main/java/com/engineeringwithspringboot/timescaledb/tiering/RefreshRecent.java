package com.engineeringwithspringboot.timescaledb.tiering;

import com.engineeringwithspringboot.timescaledb.db.Rollups;
import java.time.OffsetDateTime;
import org.springframework.stereotype.Component;

/**
 * Refreshes only where raw samples still exist: a refresh policy's start offset shorter than the retention
 * policy's drop_after. Late samples can only land in that window anyway; older buckets are final.
 */
@Component("refresh-recent")
class RefreshRecent implements RollupRefresh {

    private final Rollups rollups;

    RefreshRecent(Rollups rollups) {
        this.rollups = rollups;
    }

    @Override
    public void refresh(OffsetDateTime rawKeptFrom) {
        rollups.refresh("cpu_tier_1h", rawKeptFrom, null);
    }
}
