package com.engineeringwithspringboot.newsaggregator.publishers;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/** A publisher's state: its items (newest first in the feed), what it served, and the test knobs. */
final class Publisher {

    /** What a publisher id may be: it is written into URL paths and XML. */
    static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,62}");

    /** Items kept in the feed document, as most publishers trim theirs. */
    static final int FEED_SIZE = 50;

    final String id;
    final String name;
    final String region;
    final boolean websub;
    private final Map<String, Item> items = new LinkedHashMap<>();
    private Instant lastModified = Instant.EPOCH;

    final AtomicLong feedRequests = new AtomicLong();
    final AtomicLong notModified = new AtomicLong();
    final AtomicLong feedBytes = new AtomicLong();
    final AtomicLong imageRequests = new AtomicLong();
    final AtomicLong pushesSent = new AtomicLong();
    final AtomicLong pushesDropped = new AtomicLong();
    final AtomicInteger dropNextPushes = new AtomicInteger();
    final AtomicReference<CountDownLatch> imageHold = new AtomicReference<>();

    Publisher(String id, String name, String region, boolean websub) {
        this.id = id;
        this.name = name;
        this.region = region;
        this.websub = websub;
    }

    synchronized void put(Item item) {
        items.put(item.guid(), item);
        if (item.updatedAt().isAfter(lastModified)) {
            lastModified = item.updatedAt();
        }
    }

    synchronized Item item(String guid) {
        return items.get(guid);
    }

    /** Changes one item in one step (read, change, write), so concurrent corrections don't undo each other. */
    synchronized Item update(String guid, UnaryOperator<Item> change) {
        var item = items.get(guid);
        if (item == null) {
            return null;
        }
        var changed = change.apply(item);
        put(changed);
        return changed;
    }

    /** The feed's items and its Last-Modified, read together (a publication can't fall between them). */
    record Snapshot(List<Item> items, Instant lastModified) {
    }

    synchronized Snapshot snapshot() {
        return new Snapshot(feed(), lastModified);
    }

    /** The newest {@link #FEED_SIZE} items, newest first (by publication time, then guid). */
    synchronized List<Item> feed() {
        var all = new ArrayList<>(items.values());
        all.sort((a, b) -> {
            int byTime = b.publishedAt().compareTo(a.publishedAt());
            return byTime != 0 ? byTime : b.guid().compareTo(a.guid());
        });
        return List.copyOf(all.subList(0, Math.min(FEED_SIZE, all.size())));
    }

    synchronized Instant lastModified() {
        return lastModified;
    }
}
