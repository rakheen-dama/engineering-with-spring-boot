package com.engineeringwithspringboot.timescaledb.lookup;

import org.springframework.stereotype.Component;

/**
 * {@code sparse_index = 'bloom(request_id)'}: each batch carries a bloom filter of its request ids. A batch whose
 * filter says "definitely not here" is skipped without decompressing; a false positive costs one batch.
 */
@Component("bloom")
class Bloom implements RequestLookup {

    @Override
    public String table() {
        return "requests_bloom";
    }
}
