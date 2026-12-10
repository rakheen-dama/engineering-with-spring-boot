package com.engineeringwithspringboot.datamodeling.widecolumn;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class SqlShapedTest extends ListingTablesContractTest {

    @Override
    protected String strategy() {
        return "sql-shaped";
    }
}
