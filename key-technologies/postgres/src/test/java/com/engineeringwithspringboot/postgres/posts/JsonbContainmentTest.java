package com.engineeringwithspringboot.postgres.posts;

class JsonbContainmentTest extends TaggedVideosContractTest {

    @Override
    protected String strategy() {
        return "jsonb-containment";
    }
}
