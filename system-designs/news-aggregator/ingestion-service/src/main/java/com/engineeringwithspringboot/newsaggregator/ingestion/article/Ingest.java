package com.engineeringwithspringboot.newsaggregator.ingestion.article;

import com.engineeringwithspringboot.newsaggregator.ingestion.publishers.Publisher;
import com.engineeringwithspringboot.newsaggregator.ingestion.rss.FeedItem;
import com.engineeringwithspringboot.newsaggregator.ingestion.thumbnails.ThumbnailStep;
import java.time.InstantSource;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** One way in for every sighting, polled or pushed: identity, thumbnails (episode 7), store and publish. */
@Component
public class Ingest {

    /** How many items a feed document or a push had, and what became of them. */
    public record Result(int seen, int created, int changed) {
    }

    private final Articles articles;
    private final ThumbnailStep thumbnails;
    private final InstantSource clock;

    Ingest(Articles articles, ThumbnailStep thumbnails, InstantSource clock) {
        this.articles = articles;
        this.thumbnails = thumbnails;
        this.clock = clock;
    }

    public Result ingest(Publisher publisher, List<FeedItem> items, String via) {
        int created = 0;
        int changed = 0;
        for (var item : items) {
            var known = articles.known(publisher, item);
            var id = known.orElseGet(UUID::randomUUID);
            var thumbs = known.isPresent() ? null : thumbnails.beforeStoring(id, item);
            switch (articles.accept(publisher, item, via, clock.instant(), id, thumbs)) {
                case NEW -> created++;
                case CHANGED -> changed++;
                default -> { }
            }
        }
        return new Result(items.size(), created, changed);
    }
}
