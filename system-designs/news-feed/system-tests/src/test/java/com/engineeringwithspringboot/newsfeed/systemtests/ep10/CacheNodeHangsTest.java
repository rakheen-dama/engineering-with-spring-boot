package com.engineeringwithspringboot.newsfeed.systemtests.ep10;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.CacheNodes;
import org.junit.jupiter.api.Test;

/** A cache node that hangs costs its readers a timeout now and then, never their feed. */
class CacheNodeHangsTest extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.POSTS, "posts.redis.timeout", "200ms");
    }

    @Test
    void theFeedIsStillThere() {
        activeReader("ada", "bob");
        var id = post("bob", "hello");
        eventually("copied", () -> stored("ada").contains(id), true);
        CacheNodes.whileOneHangs(() -> {
            for (int i = 0; i < 30; i++) {
                assertThat(top("ada", 1)).containsExactly("hello");
            }
        });
    }
}
