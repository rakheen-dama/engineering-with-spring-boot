package com.engineeringwithspringboot.timescaledb.cardinality;

import org.springframework.stereotype.Component;

/** {@code segmentby = 'host'}: a handful of segments, so batches fill up to 1,000 rows. */
@Component("segment-by-host")
class SegmentByHost implements RequestLayout {

    @Override
    public String table() {
        return "requests_by_host";
    }
}
