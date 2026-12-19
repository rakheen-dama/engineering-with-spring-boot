package com.engineeringwithspringboot.newsfeed.systemtests.ep02;

/** The post id has the time in front and is unique: the next page starts exactly after the last post. */
class PostIdCursorTest extends PagingContract {

    @Override
    String cursor() {
        return "post-id";
    }
}
