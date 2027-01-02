package com.engineeringwithspringboot.showcase.instagram.feed.read;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Where a page came from. */
enum Source {

    @JsonProperty("stored") STORED,
    /** From all accounts followed, on the spot. */
    @JsonProperty("built") BUILT
}
