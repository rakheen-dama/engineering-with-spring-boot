package com.engineeringwithspringboot.showcase.instagram.feed.read;

import com.engineeringwithspringboot.showcase.instagram.feed.PostRef;
import java.util.List;

/**
 * Which posts a page has.
 *
 * @param missing null: nothing; else it is partial, and this can't be had right now
 */
record Page(List<PostRef> posts, Source source, Missing missing, long revision, List<Fact> facts) {
}
