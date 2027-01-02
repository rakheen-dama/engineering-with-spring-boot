package com.engineeringwithspringboot.showcase.instagram.feed.read;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.instagram.feed.support.FeedTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/** What many ask at the same time is asked once, and the slowest of them waits no longer than one alone: as many as the gateway lets through. */
class ManyAtOnceTest extends FeedTest {

    private static final int MANY = 45;

    private record Answer(JsonNode page, Duration took) {
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/feed", "/api/feed/newest"})
    void oneReaderWhileFollowServiceIsFrozen(String path) {
        var ana = reader("ana");
        everybody(path, Collections.nCopies(MANY, ana));
        readers.changed(ana);                                           // what was kept belongs to the revision before
        NEIGHBOURS.followService.freeze();
        int asked = NEIGHBOURS.asked("GET /internal/people/" + ana + "/popular-following").size();
        var slowest = slowestOf(3, path, Collections.nCopies(MANY, ana));
        assertThat(slowest).as("the slowest of %d", MANY).isLessThan(Duration.ofSeconds(1));
        assertThat(NEIGHBOURS.asked("GET /internal/people/" + ana + "/popular-following").size() - asked).as("questions, in three rounds").isLessThanOrEqualTo(9);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/feed", "/api/feed/newest"})
    void manyReadersOfAPopularAuthorWhosePostsCantBeFetched(String path) {
        var star = somebody("star");
        NEIGHBOURS.popular(star);
        var fans = IntStream.range(0, MANY).mapToObj(i -> reader("fan", star)).toList();
        NEIGHBOURS.postService.freeze("GET /internal/authors/.*");
        var slowest = slowestOf(3, path, fans);
        assertThat(slowest).as("the slowest of %d", MANY).isLessThan(Duration.ofSeconds(1));
        assertThat(NEIGHBOURS.asked("GET /internal/authors/" + star + "/posts.*")).as("questions, in three rounds").hasSizeLessThanOrEqualTo(9);
        int asked = NEIGHBOURS.asked("GET /internal/authors/" + star + "/posts.*").size();
        await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(4)).untilAsserted(() -> assertThat(NEIGHBOURS.asked("GET /internal/authors/" + star + "/posts.*"))
                .as("nobody who has given up is still in line with a question").hasSize(asked));
    }

    @Test
    void whenAllIsWellTheNeighboursAreAskedOnce() {
        var star = somebody("star");
        NEIGHBOURS.popular(star);
        var post = post(star, 1);
        var ana = reader("ana", star);
        var answers = everybody("/api/feed/newest", Collections.nCopies(MANY, ana));
        assertThat(answers).allSatisfy(answer -> {
            assertThat(items(answer.page())).isEqualTo(ids(post));
            assertThat(answer.page().get("partial").asBoolean()).isFalse();
        });
        assertThat(NEIGHBOURS.asked("GET /internal/people/" + ana + "/popular-following")).hasSize(1);
        assertThat(NEIGHBOURS.asked("GET /internal/authors/" + star + "/posts.*")).hasSize(1);
    }

    /** A failure is everybody's who waited for it, and nobody's after that. */
    @Test
    void afterAFailureItIsAskedAgain() {
        var star = somebody("star");
        NEIGHBOURS.popular(star);
        var post = post(star, 1);
        var ana = reader("ana", star);
        NEIGHBOURS.followService.refuse(503);
        assertThat(newest(ana).get("partial").asBoolean()).isTrue();
        NEIGHBOURS.followService.well();
        NEIGHBOURS.postService.refuse(503);
        assertThat(newest(ana).get("partial").asBoolean()).isTrue();
        NEIGHBOURS.postService.well();
        assertThat(items(newest(ana))).isEqualTo(ids(post));
    }

    /** The best of some rounds: this laptop does other things too, which make a round slower and never faster. */
    private Duration slowestOf(int rounds, String path, List<String> readers) {
        return IntStream.range(0, rounds).mapToObj(i -> {
            var answers = everybody(path, readers);
            assertThat(answers).allMatch(answer -> answer.page().get("partial").asBoolean());
            return answers.stream().map(Answer::took).max(Comparator.naturalOrder()).orElseThrow();
        }).min(Comparator.naturalOrder()).orElseThrow();
    }

    /** All at the same moment. */
    private List<Answer> everybody(String path, List<String> readers) {
        var start = new CountDownLatch(1);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                var running = readers.stream().map(reader -> threads.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    long began = System.nanoTime();
                    var reply = api.get(reader, path);
                    assertThat(reply.status()).isEqualTo(200);
                    return new Answer(reply.body(), Duration.ofNanos(System.nanoTime() - began));
                })).toList();
                start.countDown();
                var answers = new ArrayList<Answer>();
                for (var one : running) {
                    answers.add(one.get(60, TimeUnit.SECONDS));
                }
                return answers;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            } finally {
                start.countDown();
            }
        }
    }
}
