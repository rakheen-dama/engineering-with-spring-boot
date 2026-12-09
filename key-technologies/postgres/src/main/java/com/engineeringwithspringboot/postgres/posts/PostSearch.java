package com.engineeringwithspringboot.postgres.posts;

import com.engineeringwithspringboot.postgres.db.Query;

/** Episode 3: the search box. Returns {@code id}, best match first, at most 20. */
public interface PostSearch {

    Query search(String text);
}
