package com.engineeringwithspringboot.showcase.instagram.feed.read;

import com.engineeringwithspringboot.showcase.instagram.feed.PostRef;
import com.engineeringwithspringboot.showcase.instagram.feed.UuidV7;
import com.engineeringwithspringboot.showcase.instagram.feed.feeds.Entries;
import com.engineeringwithspringboot.showcase.instagram.feed.feeds.Readers;
import com.engineeringwithspringboot.showcase.instagram.feed.feeds.Readers.Reader;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Away;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/** Which posts a page has (contracts/feeds.md, "A page"; the order of the steps is the contract's). */
@Component
class Feed {

    private final Entries entries;
    private final Readers readers;
    private final PopularPosts popular;
    private final Everything everything;
    private final InstantSource clock;

    Feed(Entries entries, Readers readers, PopularPosts popular, Everything everything, InstantSource clock) {
        this.entries = entries;
        this.readers = readers;
        this.popular = popular;
        this.everything = everything;
        this.clock = clock;
    }

    /**
     * The stored feed has every post down to its floor, except the popular accounts', which are fetched. So the newest of both together are
     * right as long as the page doesn't reach below the floor. If it does, or isn't full, what is stored has ended and the feed may go on.
     *
     * <p>The reader's row is read before the entries, for the revision: if a follow changes the feed in between, the page has an old number
     * and will look again. And once more after them, for the floor, which a backfill raises before it stores anything.
     */
    Page page(String me, String before, int limit) {
        var facts = new ArrayList<Fact>();
        var reader = readers.get(me);
        if (!readers.upToDate(reader)) {
            try {
                facts.add(Fact.firstVisit(everything.store(me)));
            } catch (Away e) {
                return partial(entries.page(me, before, limit), Missing.OLDER_POSTS, e, reader.revision(), facts);
            }
        } else {
            readers.visit(me, reader);
        }
        var stored = entries.page(me, before, limit);
        var floor = floor(readers.get(me));

        PopularPosts.Found theirs;
        try {
            theirs = popular.of(me, reader.revision(), before, limit);
        } catch (Away e) {
            return partial(stored, Missing.POPULAR_ACCOUNTS, e, reader.revision(), facts);
        }
        var page = PostRef.newest(limit, Stream.of(stored, theirs.posts()));
        if (page.size() == limit && page.getLast().postId().compareTo(floor) >= 0) {
            facts.add(Fact.stored(stored.size(), theirs.accounts()));
            return new Page(page, Source.STORED, null, reader.revision(), facts);
        }
        try {
            var all = everything.of(me, before, limit);
            facts.add(Fact.built(all.accounts()));
            return new Page(all.posts(), Source.BUILT, null, reader.revision(), facts);
        } catch (Away e) {
            return partial(page, Missing.OLDER_POSTS, e, reader.revision(), facts);
        }
    }

    /** What is stored at the top, and the popular accounts' newest. Builds nothing and marks no visit. */
    Page newest(String me, int limit) {
        var reader = readers.get(me);
        var stored = entries.page(me, null, limit);
        try {
            var theirs = popular.of(me, reader.revision(), null, limit);
            return new Page(PostRef.newest(limit, Stream.of(stored, theirs.posts())), Source.STORED, null, reader.revision(), List.of());
        } catch (Away e) {
            return new Page(stored, Source.STORED, Missing.POPULAR_ACCOUNTS, reader.revision(), List.of());
        }
    }

    private static Page partial(List<PostRef> posts, Missing missing, Away why, long revision, List<Fact> facts) {
        facts.add(Fact.partial(why, missing));
        return new Page(posts, Source.STORED, missing, revision, facts);
    }

    /** Below this id the stored feed may have holes: never filled, or expired. */
    private String floor(Reader reader) {
        var kept = UuidV7.firstAt(clock.instant().minus(Entries.KEPT));
        return reader.floor().compareTo(kept) > 0 ? reader.floor() : kept;
    }
}
