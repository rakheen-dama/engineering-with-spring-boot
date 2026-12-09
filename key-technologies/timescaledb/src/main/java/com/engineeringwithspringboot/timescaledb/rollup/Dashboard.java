package com.engineeringwithspringboot.timescaledb.rollup;

import com.engineeringwithspringboot.timescaledb.db.Query;
import java.time.OffsetDateTime;

/** Episode 5: the hourly CPU chart, one point per host per hour. Rows: bucket, host, usage. */
public interface Dashboard {

    Query hourly(OffsetDateTime from, OffsetDateTime to);
}
