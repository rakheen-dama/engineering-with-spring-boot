package com.engineeringwithspringboot.newsfeed.posts.cache;

import com.engineeringwithspringboot.newsfeed.posts.Post;
import com.engineeringwithspringboot.newsfeed.posts.PostStore;
import java.util.List;

/**
 * Episode 10's first ❌ option: every read goes to DynamoDB. A post is one item, on one partition, and a partition gives
 * 3,000 read units a second, however large the table.
 */
class NoCache implements PostReads {

    private final PostStore store;

    NoCache(PostStore store) {
        this.store = store;
    }

    @Override
    public List<Post> byIds(List<String> ids) {
        return store.byIds(ids);
    }

    @Override
    public void changed(String postId) {
        // no copies
    }
}
