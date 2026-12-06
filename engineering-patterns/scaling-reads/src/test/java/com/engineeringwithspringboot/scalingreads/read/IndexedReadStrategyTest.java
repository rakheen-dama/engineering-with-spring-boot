package com.engineeringwithspringboot.scalingreads.read;

import com.engineeringwithspringboot.scalingreads.ProductReadContractTest;

class IndexedReadStrategyTest extends ProductReadContractTest {

    @Override
    protected String strategy() {
        return "indexed";
    }
}
