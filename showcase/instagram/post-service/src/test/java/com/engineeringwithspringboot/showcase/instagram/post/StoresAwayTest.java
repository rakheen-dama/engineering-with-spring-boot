package com.engineeringwithspringboot.showcase.instagram.post;

import static com.engineeringwithspringboot.showcase.instagram.post.support.Person.FINGERPRINT;
import static com.engineeringwithspringboot.showcase.instagram.post.support.Person.file;
import static com.engineeringwithspringboot.showcase.instagram.post.support.Person.newKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.instagram.post.support.Api;
import com.engineeringwithspringboot.showcase.instagram.post.support.Dynamo;
import com.engineeringwithspringboot.showcase.instagram.post.support.Ids;
import com.engineeringwithspringboot.showcase.instagram.post.support.PostTest;
import com.engineeringwithspringboot.showcase.instagram.post.support.Queues;
import com.engineeringwithspringboot.showcase.instagram.post.support.Together;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/**
 * Gap 6: whatever a request needs and can't have is a 503 in time, never a 500; and what it doesn't need, it goes on without. Storage is in
 * AnnouncingTest and FinishingTest, Redis in PostCacheTest.
 */
class StoresAwayTest extends PostTest {

    @Test
    void withoutDynamoDB() {
        var draft = ben.sent();
        var processing = ben.processing();
        var post = Ids.timed(Instant.now());
        List<Supplier<Api.Reply>> everything = List.of(
                () -> api.get(ben.id(), "/api/drafts"),
                () -> ben.announce(newKey(), file("photo", "x", 1)),
                () -> ben.get(draft),
                () -> ben.upload(draft),
                () -> ben.addresses(draft, FINGERPRINT, 1),
                () -> ben.report(draft, 1, "x"),
                () -> ben.finish(draft),
                () -> ben.discard(draft),
                () -> ben.start(processing, "run-2"),
                () -> ben.ready(processing),
                () -> ben.refused(processing, "damaged"),
                () -> api.send("GET", PROCESSING, null, "/internal/drafts/waiting", null),
                () -> api.get(ben.id(), "/api/posts/" + post),
                () -> api.get(ben.id(), "/api/people/" + ben.id() + "/posts"),
                () -> api.send("POST", FEED, null, "/internal/posts/batch", "{\"postIds\":[\"" + post + "\"]}"),
                () -> api.send("GET", FEED, null, "/internal/authors/" + ben.id() + "/posts?limit=1", null),
                () -> api.send("POST", FEED, null, "/internal/authors/posts", "{\"authorIds\":[\"" + ben.id() + "\"],\"limit\":1}"));
        Dynamo.whilePaused(() -> {
            var began = System.nanoTime();
            var answers = Together.run(everything.size(), i -> everything.get(i).get());
            assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(5));
            assertThat(answers).allSatisfy(answer -> isProblem(answer, 503, "database-unavailable"));
        });
        // Nobody knows whether those writes went through: one that DynamoDB had taken is done late. But never half of one.
        assertThat(ben.ready(processing).status()).isIn(200, 409);
        assertThat(posts(ben)).hasSize(status(processing).equals("posted") ? 1 : 0);
        assertThat(ben.post()).isNotEmpty();
    }

    @Test
    void withoutSqsPostsWaitInTheStream() {
        Queues.whilePaused(() -> assertThat(ben.post()).isNotEmpty());
        await().atMost(Duration.ofSeconds(20)).until(() -> Queues.take(QUEUE).stream().anyMatch(message -> message.body().contains(ben.id())));
    }
}
