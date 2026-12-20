package com.engineeringwithspringboot.newsfeed.posts.cache;

import com.engineeringwithspringboot.newsfeed.posts.Post;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Episode 10's fix: any node may hold any post, and each request asks one at random. A viral post is soon on all of
 * them and its reads are spread over all of them. The price: the nodes hold the same posts, so together they hold
 * fewer, and a post is loaded once for each node.
 */
class RedundantCache implements PostReads {

    private final List<CacheNode> nodes;
    private final ReadThrough readThrough;

    RedundantCache(List<CacheNode> nodes, ReadThrough readThrough) {
        this.nodes = nodes;
        this.readThrough = readThrough;
    }

    @Override
    public List<Post> byIds(List<String> ids) {
        return readThrough.read(nodes.get(ThreadLocalRandom.current().nextInt(nodes.size())), ids);
    }

    /** Best effort, on every node. One that can't be reached keeps its copy until it expires (episode 10b). */
    @Override
    public void changed(String postId) {
        nodes.forEach(node -> node.remove(postId));
    }
}
