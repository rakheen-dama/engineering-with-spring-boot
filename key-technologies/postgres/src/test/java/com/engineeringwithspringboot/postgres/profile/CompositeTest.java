package com.engineeringwithspringboot.postgres.profile;

class CompositeTest extends LatestPostsContractTest {

    @Override
    protected String strategy() {
        return "composite";
    }
}
