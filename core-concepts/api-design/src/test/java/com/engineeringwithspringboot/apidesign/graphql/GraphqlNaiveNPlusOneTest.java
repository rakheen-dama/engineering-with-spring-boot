package com.engineeringwithspringboot.apidesign.graphql;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class GraphqlNaiveNPlusOneTest extends NPlusOneContractTest {

    @Override
    protected String strategy() {
        return "graphql-naive";
    }
}
