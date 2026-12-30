package com.engineeringwithspringboot.showcase.uber.location.drivers;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;

/**
 * Something the backend did, for "Behind the scenes" (contracts/README.md, "Facts"). Shards are counted from 1 in texts.
 *
 * @param at the time that {@code {at}} in the text stands for, if it has one
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record Fact(String key, String text, Instant at) {

    static Fact regionsAsked(Search search, int shards) {
        int regions = search.asked().size();
        return new Fact("regions-asked", regions + (regions == 1 ? " region on " : " regions on ") + search.shards() + " of " + shards
                + " shards asked", null);
    }
}
