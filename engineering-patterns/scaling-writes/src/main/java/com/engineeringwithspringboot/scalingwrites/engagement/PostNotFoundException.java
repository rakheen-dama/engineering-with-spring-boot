package com.engineeringwithspringboot.scalingwrites.engagement;

public class PostNotFoundException extends RuntimeException {

    public PostNotFoundException(long postId) {
        super("No post with id " + postId);
    }
}
