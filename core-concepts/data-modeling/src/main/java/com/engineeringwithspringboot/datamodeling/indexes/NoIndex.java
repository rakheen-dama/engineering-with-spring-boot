package com.engineeringwithspringboot.datamodeling.indexes;

import org.springframework.stereotype.Component;

/** ❌ Only the primary key. Postgres reads the whole table to find one seller's rows. */
@Component("no-index")
class NoIndex implements ShopPage {

    @Override
    public String schema() {
        return "no_index";
    }
}
