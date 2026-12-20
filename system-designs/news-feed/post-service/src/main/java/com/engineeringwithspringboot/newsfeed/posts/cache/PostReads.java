package com.engineeringwithspringboot.newsfeed.posts.cache;

import com.engineeringwithspringboot.newsfeed.posts.Post;
import java.util.List;

/** Episode 10: reading posts by id, the one thing every feed page does. */
public interface PostReads {

    /** Those of the posts that exist. */
    List<Post> byIds(List<String> ids);

    /** The post was edited: copies of it are wrong now. */
    void changed(String postId);
}
