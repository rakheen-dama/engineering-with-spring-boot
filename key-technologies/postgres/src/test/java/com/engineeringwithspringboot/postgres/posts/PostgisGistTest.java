package com.engineeringwithspringboot.postgres.posts;

class PostgisGistTest extends NearbyPostsContractTest {

    @Override
    protected String strategy() {
        return "postgis-gist";
    }
}
