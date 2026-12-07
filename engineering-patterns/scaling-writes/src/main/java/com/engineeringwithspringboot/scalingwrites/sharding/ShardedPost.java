package com.engineeringwithspringboot.scalingwrites.sharding;

public record ShardedPost(long id, int slot, long userId, String country, String content, long likeCount) {
}
