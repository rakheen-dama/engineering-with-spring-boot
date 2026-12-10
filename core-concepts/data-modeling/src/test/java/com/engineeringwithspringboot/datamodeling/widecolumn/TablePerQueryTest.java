package com.engineeringwithspringboot.datamodeling.widecolumn;

class TablePerQueryTest extends ListingTablesContractTest {

    @Override
    protected String strategy() {
        return "table-per-query";
    }
}
