package com.engineeringwithspringboot.newsfeed.posts.publish;

/** Test seam: the moment after the post is saved. The system tests "crash" here (episode 4b). */
public interface PublishHook {

    void savedNotQueued(String postId);
}
