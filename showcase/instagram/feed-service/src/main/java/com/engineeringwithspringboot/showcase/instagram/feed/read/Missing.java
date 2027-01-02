package com.engineeringwithspringboot.showcase.instagram.feed.read;

import com.fasterxml.jackson.annotation.JsonProperty;

/** What a partial page may lack. */
enum Missing {

    @JsonProperty("popular-accounts") POPULAR_ACCOUNTS,
    @JsonProperty("older-posts") OLDER_POSTS
}
