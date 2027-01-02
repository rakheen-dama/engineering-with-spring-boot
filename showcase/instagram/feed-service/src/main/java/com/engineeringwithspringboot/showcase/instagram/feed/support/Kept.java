package com.engineeringwithspringboot.showcase.instagram.feed.support;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.micrometer.context.ContextSnapshotFactory;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;

/**
 * What many ask for at the same time, kept for some seconds. The first one who asks starts the question, everybody who comes meanwhile waits for
 * the same answer, and a failure is all of theirs too: nobody waits for one question after another. It isn't kept, so the next one asks anew.
 */
public final class Kept<K, V> {

    private static final ContextSnapshotFactory CONTEXT = ContextSnapshotFactory.builder().build();

    private final Cache<K, CompletableFuture<V>> answers;

    public Kept(Duration time, int most) {
        this.answers = Caffeine.newBuilder().expireAfterWrite(time).maximumSize(most).build();
    }

    /** @param question has an end of its own. It runs on a thread of its own: whoever started it may give up sooner than those who joined */
    public V get(K key, Supplier<V> question) {
        var mine = new CompletableFuture<V>();
        var theirs = answers.asMap().putIfAbsent(key, mine);
        if (theirs != null) {
            return await(theirs);
        }
        Thread.ofVirtual().start(CONTEXT.captureAll().wrap(() -> {
            try {
                mine.complete(question.get());
            } catch (Throwable e) {
                answers.asMap().remove(key, mine);
                mine.completeExceptionally(e);
            }
        }));
        return await(mine);
    }

    private static <V> V await(CompletableFuture<V> answer) {
        try {
            return answer.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        } catch (ExecutionException e) {
            switch (e.getCause()) {
                case RuntimeException failure -> throw failure;
                case Error failure -> throw failure;
                default -> throw new IllegalStateException(e.getCause());
            }
        }
    }
}
