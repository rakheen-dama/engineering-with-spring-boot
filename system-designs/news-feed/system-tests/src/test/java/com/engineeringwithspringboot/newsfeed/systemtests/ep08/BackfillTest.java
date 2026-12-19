package com.engineeringwithspringboot.newsfeed.systemtests.ep08;

/** The author's recent posts are put into the follower's feed. */
class BackfillTest extends NewFollowContract {

    @Override
    String onFollow() {
        return "backfill";
    }
}
