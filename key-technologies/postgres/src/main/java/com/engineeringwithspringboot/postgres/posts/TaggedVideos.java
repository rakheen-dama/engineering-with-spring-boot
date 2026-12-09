package com.engineeringwithspringboot.postgres.posts;

import com.engineeringwithspringboot.postgres.db.Query;

/** Episode 4: video posts with a hashtag, from the JSONB {@code metadata} column. Returns {@code id}. */
public interface TaggedVideos {

    Query videosTagged(String hashtag);
}
