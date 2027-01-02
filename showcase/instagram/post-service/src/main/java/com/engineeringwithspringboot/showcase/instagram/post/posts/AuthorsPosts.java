package com.engineeringwithspringboot.showcase.instagram.post.posts;

import com.engineeringwithspringboot.showcase.instagram.post.support.Refused;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Collection;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;

/**
 * The newest posts of many authors together: a feed built on reading, a query for each of them. The work goes on even when its caller has
 * stopped waiting, so only a few run at once and the next ones are soon refused: piled up, they would take the memory that everybody's posts
 * are read with.
 */
@Component
class AuthorsPosts {

    static final int AT_ONCE = 4;
    private static final long WAIT_MS = 500;
    private static final int QUERIES_AT_ONCE = 32;

    private final PostTable table;
    private final Semaphore turns = new Semaphore(AT_ONCE);

    AuthorsPosts(PostTable table) {
        this.table = table;
    }

    List<Post.Ref> newest(Collection<String> authors, String before, int limit) {
        if (!freeSoon()) {
            throw new Refused(Refused.Code.BUSY);
        }
        try {
            return query(List.copyOf(new LinkedHashSet<>(authors)), before, limit);
        } finally {
            turns.release();
        }
    }

    private List<Post.Ref> query(List<String> authors, String before, int limit) {
        var newest = new Newest(limit);
        var next = new AtomicInteger();
        var failure = new AtomicReference<Throwable>();
        Runnable takeTurns = () -> {
            for (int i; failure.get() == null && (i = next.getAndIncrement()) < authors.size(); ) {
                try {
                    newest.add(table.byAuthor(authors.get(i), before, limit));
                } catch (RuntimeException | Error e) {
                    failure.compareAndSet(null, e);
                }
            }
        };
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < Math.min(QUERIES_AT_ONCE, authors.size()); i++) {
                threads.submit(takeTurns);
            }
        }                                                    // waits for all of them
        switch (failure.get()) {
            case null -> { }
            case RuntimeException e -> throw e;
            case Throwable e -> throw (Error) e;
        }
        return newest.inOrder();
    }

    /** Keeps no more than it was asked for, however many authors there are. */
    private static final class Newest {

        private static final Comparator<Post.Ref> BY_TIME = Comparator.comparing(Post.Ref::postId);

        private final int limit;
        private final PriorityQueue<Post.Ref> kept = new PriorityQueue<>(BY_TIME);      // the oldest first

        Newest(int limit) {
            this.limit = limit;
        }

        synchronized void add(List<Post.Ref> posts) {
            for (var post : posts) {
                kept.add(post);
                if (kept.size() > limit && kept.poll() == post) {
                    return;                                  // this author's others are older still
                }
            }
        }

        synchronized List<Post.Ref> inOrder() {
            return kept.stream().sorted(BY_TIME.reversed()).toList();
        }
    }

    private boolean freeSoon() {
        try {
            return turns.tryAcquire(WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
