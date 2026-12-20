package com.engineeringwithspringboot.newsfeed.posts.cache;

import com.engineeringwithspringboot.newsfeed.posts.Post;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Episode 10's second ❌ option: each post lives on one node, chosen by its id. The three nodes hold three times as many
 * posts, but a viral post still has one home, and that node gets all its reads.
 */
class ShardedCache implements PostReads {

    private final List<CacheNode> nodes;
    private final ReadThrough readThrough;

    ShardedCache(List<CacheNode> nodes, ReadThrough readThrough) {
        this.nodes = nodes;
        this.readThrough = readThrough;
    }

    @Override
    public List<Post> byIds(List<String> ids) {
        var posts = new ArrayList<Post>();
        ids.stream().collect(Collectors.groupingBy(this::home))
                .forEach((node, theirs) -> posts.addAll(readThrough.read(node, theirs)));
        return posts;
    }

    @Override
    public void changed(String postId) {
        home(postId).remove(postId);
    }

    private CacheNode home(String postId) {
        return nodes.get(Math.floorMod(postId.hashCode(), nodes.size()));
    }
}
