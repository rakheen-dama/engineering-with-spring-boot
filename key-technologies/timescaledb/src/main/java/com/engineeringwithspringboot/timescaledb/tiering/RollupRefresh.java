package com.engineeringwithspringboot.timescaledb.tiering;

import java.time.OffsetDateTime;

/** Episode 8: what the hourly rollup's refresh job recomputes, once raw samples expire after seven days. */
public interface RollupRefresh {

    /** Brings {@code cpu_tier_1h} up to date. Raw samples before {@code rawKeptFrom} have been dropped. */
    void refresh(OffsetDateTime rawKeptFrom);
}
