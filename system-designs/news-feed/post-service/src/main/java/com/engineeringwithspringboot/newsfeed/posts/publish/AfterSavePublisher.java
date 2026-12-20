package com.engineeringwithspringboot.newsfeed.posts.publish;

import com.engineeringwithspringboot.newsfeed.posts.Post;

/**
 * Episode 4b's ❌ option: save the post, then queue it. Two writes to two systems: if the process dies between them, the
 * post is there and nobody's feed will ever show it.
 */
class AfterSavePublisher implements Publisher {

    private final FanoutQueue queue;
    private final PublishHook hook;

    AfterSavePublisher(FanoutQueue queue, PublishHook hook) {
        this.queue = queue;
        this.hook = hook;
    }

    @Override
    public void saved(Post post) {
        hook.savedNotQueued(post.postId());
        queue.send(new Post.Ref(post.postId(), post.authorId()));
    }
}
