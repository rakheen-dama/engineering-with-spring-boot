package com.engineeringwithspringboot.timescaledb.cardinality;

/**
 * Episode 3: what the columnstore segments the requests by. The layout is the table's DDL (V3__columnstore.sql);
 * sealing is the same for both ({@code Columnstore.convert}).
 */
public interface RequestLayout {

    String table();
}
