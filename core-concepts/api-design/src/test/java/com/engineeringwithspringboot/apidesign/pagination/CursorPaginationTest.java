package com.engineeringwithspringboot.apidesign.pagination;

class CursorPaginationTest extends PaginationContractTest {

    @Override
    protected String strategy() {
        return "cursor";
    }
}
