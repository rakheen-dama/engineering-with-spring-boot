package com.engineeringwithspringboot.postgres.profile;

class CoveringTest extends LatestPostsContractTest {

    @Override
    protected String strategy() {
        return "covering";
    }
}
