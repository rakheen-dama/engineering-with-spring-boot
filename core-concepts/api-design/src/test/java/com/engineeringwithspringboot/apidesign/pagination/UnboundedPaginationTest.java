package com.engineeringwithspringboot.apidesign.pagination;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class UnboundedPaginationTest extends PaginationContractTest {

    @Override
    protected String strategy() {
        return "unbounded";
    }
}
