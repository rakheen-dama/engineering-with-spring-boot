package com.engineeringwithspringboot.apidesign.pagination;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class OffsetPaginationTest extends PaginationContractTest {

    @Override
    protected String strategy() {
        return "offset";
    }
}
