package com.engineeringwithspringboot.timescaledb.model;

import org.springframework.stereotype.Component;

/** A hypertable: one chunk per day, so a time range reads only the days it covers. */
@Component("hypertable")
class Hypertable implements Metrics {

    @Override
    public String table() {
        return "cpu";
    }
}
