package com.engineeringwithspringboot.timescaledb.lookup;

import org.springframework.stereotype.Component;

/**
 * ❌ Batches know their time range (min/max metadata) and their host (the segment), but nothing about which
 * request ids they hold. Every batch in the time range is decompressed to compare its ids.
 */
@Component("no-bloom")
class NoBloom implements RequestLookup {

    @Override
    public String table() {
        return "requests_by_host";
    }
}
