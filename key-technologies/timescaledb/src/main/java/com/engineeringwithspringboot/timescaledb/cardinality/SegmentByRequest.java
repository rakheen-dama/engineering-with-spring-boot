package com.engineeringwithspringboot.timescaledb.cardinality;

import org.springframework.stereotype.Component;

/**
 * ❌ {@code segmentby = 'request_id'}: a unique value as the segment, which is the lesson's "user id as a tag".
 * A batch never spans two segments, so every batch holds one row: nothing to compress, and the per-batch
 * metadata on top.
 */
@Component("segment-by-request")
class SegmentByRequest implements RequestLayout {

    @Override
    public String table() {
        return "requests_by_request";
    }
}
