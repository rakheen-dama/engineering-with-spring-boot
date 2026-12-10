package com.engineeringwithspringboot.apigateway.backend;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * Public product data: the same for every caller, and the backend says so ({@code Cache-Control: public}).
 * {@code GET /catalog/items/{id}} reads an item; {@code PUT /catalog/items/{id}} with a number in the body
 * sets its price (episode 9).
 *
 * <p>One explicit fault knob, for episodes 9b and 10: {@link #holdReads()} makes every read work out its
 * answer and then wait until {@link #releaseReads()}: a slow catalog. In 9b a price change lands while a read
 * that already saw the old price is held; in 10 a burst of readers piles up on a cold item.
 */
public final class Catalog implements Function<Received, Reply> {

    private static final long DEFAULT_PRICE_CENTS = 1999;
    private static final long MAX_HOLD_SECONDS = 30;

    private final Map<String, Long> prices = new ConcurrentHashMap<>();
    private final AtomicReference<CountDownLatch> hold = new AtomicReference<>();

    public void holdReads() {
        hold.set(new CountDownLatch(1));
    }

    public void releaseReads() {
        var latch = hold.getAndSet(null);
        if (latch != null) latch.countDown();
    }

    void reset() {
        prices.clear();
        releaseReads();
    }

    @Override
    public Reply apply(Received request) {
        var id = request.path().substring(request.path().lastIndexOf('/') + 1);
        if (request.method().equals("PUT")) {
            prices.put(id, Long.parseLong(request.body().strip()));
            return new Reply(204, Map.of(), "");
        }
        var reply = new Reply(200,
                Map.of("Content-Type", "application/json", "Cache-Control", "public, max-age=60"),
                Json.write(Map.of("id", id, "name", "Item " + id, "priceCents", prices.getOrDefault(id, DEFAULT_PRICE_CENTS))));
        var latch = hold.get();
        if (latch != null) await(latch);   // the price is already read: only the reply is late
        return reply;
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(MAX_HOLD_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
