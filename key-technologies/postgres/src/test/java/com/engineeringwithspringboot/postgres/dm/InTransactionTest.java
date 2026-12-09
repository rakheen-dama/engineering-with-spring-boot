package com.engineeringwithspringboot.postgres.dm;

class InTransactionTest extends DmThreadsContractTest {

    @Override
    protected String strategy() {
        return "transaction";
    }
}
