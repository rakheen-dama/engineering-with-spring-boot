package com.engineeringwithspringboot.elasticsearch.pagination;

class PointInTimeTest extends PagerContractTest {

    @Override
    protected String strategy() {
        return "pit";
    }
}
