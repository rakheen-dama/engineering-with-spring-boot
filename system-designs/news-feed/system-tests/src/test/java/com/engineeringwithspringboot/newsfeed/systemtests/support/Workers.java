package com.engineeringwithspringboot.newsfeed.systemtests.support;

import com.engineeringwithspringboot.newsfeed.feed.PostRef;
import com.engineeringwithspringboot.newsfeed.feed.fanout.FeedHooks;
import java.util.function.ObjIntConsumer;

/** feed-service's workers, for a test to hold or to crash at the point it chooses. */
public final class Workers implements FeedHooks {

    private volatile ObjIntConsumer<PostRef> copies = (post, feeds) -> { };
    private volatile Runnable backfill = () -> { };

    /** Called with the post and the number of feeds it is about to be copied to. */
    public void onCopies(ObjIntConsumer<PostRef> action) {
        this.copies = action;
    }

    public void onBackfill(Runnable action) {
        this.backfill = action;
    }

    @Override
    public void beforeCopies(PostRef post, int feeds) {
        copies.accept(post, feeds);
    }

    @Override
    public void beforeBackfill(String followerId, String authorId) {
        backfill.run();
    }
}
