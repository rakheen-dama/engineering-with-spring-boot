package com.engineeringwithspringboot.newsfeed.systemtests.ep10b;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.newsfeed.posts.cache.CacheHook;
import com.engineeringwithspringboot.newsfeed.systemtests.support.CacheNodes;
import com.engineeringwithspringboot.newsfeed.systemtests.support.Gate;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

/**
 * Episode 10b: an edited post. Every cache node is told to forget it, but that can go wrong, and then each node may show
 * the old text. The requirement: nobody sees anything older than the staleness allows (here: 2 seconds).
 */
abstract class EditContract extends SystemTest {

    private volatile Runnable beforeFill = () -> { };
    private final CacheHook hook = postIds -> beforeFill.run();

    /** posts.cache-expiry */
    abstract String expiry();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.POSTS, "posts.cache-expiry", expiry()).set(Service.POSTS, "posts.staleness", "2s")
                .bean(Service.POSTS, hook);
    }

    @Test
    void anEditShowsEvenIfTheCachesDidNotHearOfIt() {
        activeReader("ada", "bob");
        var id = post("bob", "teh first version");
        eventually("copied", () -> stored("ada").contains(id), true);
        assertThat(versions("ada")).containsExactly("teh first version");        // by now every node has it

        CacheNodes.refuseDeletes(true);
        try {
            api.edit("bob", id, "the second version");
        } finally {
            CacheNodes.refuseDeletes(false);
        }
        eventually("what 40 reads show", () -> versions("ada"), Set.of("the second version"));
    }

    /** A reader gets the old text from the table; the post is edited and the caches cleared; the reader fills one. */
    @Test
    void anEditShowsEvenIfAReaderWasJustFillingACache() {
        activeReader("eve", "finn");
        var id = post("finn", "teh first version");
        eventually("copied", () -> stored("eve").contains(id), true);
        var gate = new Gate();
        beforeFill = gate::pass;
        var reader = CompletableFuture.runAsync(() -> top("eve", 1));
        gate.awaitArrival();
        beforeFill = () -> { };
        api.edit("finn", id, "the second version");
        gate.open();
        reader.join();

        eventually("what 40 reads show", () -> versions("eve"), Set.of("the second version"));
    }

    private Set<String> versions(String reader) {
        var versions = new HashSet<String>();
        for (int i = 0; i < 40; i++) {
            versions.addAll(top(reader, 1));
        }
        return versions;
    }
}
