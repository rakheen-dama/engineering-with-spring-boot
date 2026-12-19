package com.engineeringwithspringboot.newsfeed.posts.cache;

import com.engineeringwithspringboot.newsfeed.posts.Post;
import com.engineeringwithspringboot.newsfeed.posts.PostStore;
import java.util.ArrayList;
import java.util.List;

/** What the node has, and the rest from DynamoDB, which the node then keeps. */
class ReadThrough {

    private final PostStore store;
    private final CacheHook hook;

    ReadThrough(PostStore store, CacheHook hook) {
        this.store = store;
        this.hook = hook;
    }

    List<Post> read(CacheNode node, List<String> ids) {
        var posts = new ArrayList<Post>(node.get(ids));
        if (posts.size() < ids.size()) {
            var missing = new ArrayList<>(ids);
            missing.removeAll(posts.stream().map(Post::postId).toList());
            var loaded = store.byIds(missing);
            hook.loadedNotCached(missing);
            node.put(loaded);
            posts.addAll(loaded);
        }
        return posts;
    }
}
