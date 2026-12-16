package com.engineeringwithspringboot.newsaggregator.publishers;

import java.time.Instant;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** Every publisher, what they publish and correct. Publishing on a WebSub publisher pings its hub. */
@Component
public class Newsroom {

    /** What the admin API takes to publish one item. Null fields get defaults. */
    public record Draft(String title, String category, String summary, Instant publishedAt, Boolean image) {
    }

    /** A correction: a new headline, or a new image (a new file at a new URL, as a CMS stores it). */
    public record Correction(String title, Boolean newImage) {
    }

    private final Map<String, Publisher> publishers = new ConcurrentHashMap<>();
    private final InstantSource clock;
    private final Hub hub;

    Newsroom(InstantSource clock, Hub hub) {
        this.clock = clock;
        this.hub = hub;
    }

    Publisher create(String id, String name, String region, boolean websub) {
        if (id == null || !Publisher.ID.matcher(id).matches()) {
            throw new IllegalArgumentException("a publisher id is lower-case letters, digits and dashes: " + id);
        }
        return publishers.computeIfAbsent(id, i -> new Publisher(i, name == null ? i : name, region, websub));
    }

    Publisher get(String id) {
        var publisher = publishers.get(id);
        if (publisher == null) {
            throw new NotFound("no publisher " + id);
        }
        return publisher;
    }

    Collection<Publisher> all() {
        return publishers.values();
    }

    /**
     * Publishes items, all at once (a batch from the publisher's CMS). The publication time is truncated to the
     * second, as the feed will show it.
     */
    List<Item> publish(String publisherId, List<Draft> drafts) {
        var publisher = get(publisherId);
        var now = clock.instant();
        var published = new ArrayList<Item>();
        for (var draft : drafts) {
            var guid = publisher.id + "-" + UUID.randomUUID().toString().substring(0, 8);
            var title = draft.title() == null ? "Story " + guid : draft.title();
            var at = (draft.publishedAt() == null ? now : draft.publishedAt()).truncatedTo(ChronoUnit.SECONDS);
            var image = Boolean.FALSE.equals(draft.image()) ? null : guid + "-v1.jpg";
            var item = new Item(guid, slug(title, guid), title, draft.summary() == null ? "About " + title
                    : draft.summary(), draft.category() == null ? "world" : draft.category(), at, image, now);
            publisher.put(item);
            published.add(item);
        }
        hub.distribute(publisher, published);
        return published;
    }

    Item correct(String publisherId, String guid, Correction correction) {
        var publisher = get(publisherId);
        var now = clock.instant();
        var corrected = publisher.update(guid, item -> {
            var image = item.image();
            if (Boolean.TRUE.equals(correction.newImage()) && image != null) {
                int version = Integer.parseInt(image.replaceAll(".*-v(\\d+)\\.jpg$", "$1"));
                image = guid + "-v" + (version + 1) + ".jpg";
            }
            return new Item(guid, item.slug(), correction.title() == null ? item.title() : correction.title(),
                    item.summary(), item.category(), item.publishedAt(), image, now);
        });
        if (corrected == null) {
            throw new NotFound("no item " + guid);
        }
        hub.distribute(publisher, List.of(corrected));
        return corrected;
    }

    private static String slug(String title, String guid) {
        var words = title.toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        return (words.length() > 40 ? words.substring(0, 40) : words) + "-" + guid.substring(guid.length() - 8);
    }

    static final class NotFound extends RuntimeException {
        NotFound(String message) {
            super(message);
        }
    }
}
