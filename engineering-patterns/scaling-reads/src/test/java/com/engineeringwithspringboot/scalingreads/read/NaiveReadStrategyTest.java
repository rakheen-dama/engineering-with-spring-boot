package com.engineeringwithspringboot.scalingreads.read;

import com.engineeringwithspringboot.scalingreads.ProductReadContractTest;

class NaiveReadStrategyTest extends ProductReadContractTest {

    @Override
    protected String strategy() {
        return "naive";
    }
}
