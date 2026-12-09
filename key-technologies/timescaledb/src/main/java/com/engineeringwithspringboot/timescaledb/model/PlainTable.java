package com.engineeringwithspringboot.timescaledb.model;

import org.springframework.stereotype.Component;

/** Plain Postgres: the lesson's advice is to stretch this first. It answers correctly; it just has no time layout. */
@Component("plain-table")
class PlainTable implements Metrics {

    @Override
    public String table() {
        return "cpu_plain";
    }
}
