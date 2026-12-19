package com.engineeringwithspringboot.newsfeed.posts.publish;

import com.engineeringwithspringboot.newsfeed.posts.Post;

/**
 * Episode 4b's fix: nothing more to do. Saving the post wrote its change record too, and the relay
 * ({@link PublishConfig#relay}) queues it from there, now or after a restart.
 */
class StreamPublisher implements Publisher {

    private final PublishHook hook;

    StreamPublisher(PublishHook hook) {
        this.hook = hook;
    }

    @Override
    public void saved(Post post) {
        hook.savedNotQueued(post.postId());
    }
}
