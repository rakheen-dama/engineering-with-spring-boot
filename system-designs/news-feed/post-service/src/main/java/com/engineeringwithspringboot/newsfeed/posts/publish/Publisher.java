package com.engineeringwithspringboot.newsfeed.posts.publish;

import com.engineeringwithspringboot.newsfeed.posts.Post;

/** Episodes 4 and 4b: what happens, still inside the author's request, once the post is saved. */
public interface Publisher {

    /** The post is saved, but telling feed-service about it failed. */
    class NotPublished extends RuntimeException {

        NotPublished(Throwable cause) {
            super(cause);
        }
    }

    void saved(Post post);
}
