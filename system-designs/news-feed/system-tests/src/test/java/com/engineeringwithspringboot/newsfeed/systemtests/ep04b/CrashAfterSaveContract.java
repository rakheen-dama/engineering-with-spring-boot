package com.engineeringwithspringboot.newsfeed.systemtests.ep04b;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.newsfeed.posts.publish.PublishHook;
import com.engineeringwithspringboot.newsfeed.systemtests.support.Api;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.http.HttpMethod;
import org.junit.jupiter.api.Test;

/** Episode 4b: post-service dies right after saving a post. Whatever is saved has to reach the followers. */
abstract class CrashAfterSaveContract extends SystemTest {

    private final AtomicBoolean crash = new AtomicBoolean();
    private final PublishHook dies = postId -> {
        if (crash.getAndSet(false)) {
            throw new IllegalStateException("the process died here (test)");
        }
    };

    /** posts.publish */
    abstract String publish();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.POSTS, "posts.publish", publish()).bean(Service.POSTS, dies);
    }

    @Test
    void aSavedPostReachesItsFollowers() {
        activeReader("ada", "bob");
        post("bob", "first");
        eventually("ada's feed", () -> stored("ada").size(), 1);

        crash.set(true);
        clock.advance(Duration.ofSeconds(1));
        assertThat(api.tryPost("bob", "second").status()).as("the request that died").isEqualTo(500);
        system.stop(Service.POSTS);
        system.start(Service.POSTS);

        var saved = new Api(system.uri(Service.POSTS)).call(HttpMethod.GET, "test", "/internal/authors/bob/posts?limit=10",
                null).ok();
        assertThat(saved).as("saved before the crash").hasSize(2);
        eventually("ada's feed", () -> top("ada", 1), List.of("second"));
    }
}
