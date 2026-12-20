package com.engineeringwithspringboot.newsfeed.posts.cache;

import java.util.List;

/** Test seam: posts were read from DynamoDB and are about to go into the cache. Episode 10b edits one at this moment. */
public interface CacheHook {

    void loadedNotCached(List<String> postIds);
}
