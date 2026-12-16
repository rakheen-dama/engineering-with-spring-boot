package com.engineeringwithspringboot.newsaggregator.publishers;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * The compose demo ({@code publishers.demo.enabled}): nine publishers in three regions (three of them with a WebSub
 * hub) register with ingestion-service, then one of them publishes a story every {@code interval}.
 */
@Component
@ConditionalOnBooleanProperty("publishers.demo.enabled")
class Demo {

    private static final Logger log = LoggerFactory.getLogger(Demo.class);
    private static final List<String> REGIONS = List.of("US", "UK", "IN");
    private static final List<String> CATEGORIES = List.of("world", "politics", "business", "tech", "sports",
            "science", "health", "entertainment");

    private final Newsroom newsroom;
    private final PublishersProperties properties;
    private final RestClient ingestion;

    Demo(Newsroom newsroom, PublishersProperties properties, RestClient.Builder builder) {
        this.newsroom = newsroom;
        this.properties = properties;
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(Duration.ofSeconds(2));
        requests.setReadTimeout(Duration.ofSeconds(5));
        this.ingestion = builder.baseUrl(properties.demo().ingestionUrl().toString()).requestFactory(requests).build();
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        Thread.ofVirtual().name("demo-newsroom").start(this::run);
    }

    private void run() {
        for (int i = 0; i < 9; i++) {
            var region = REGIONS.get(i % REGIONS.size());
            var id = region.toLowerCase() + "-daily-" + (i / REGIONS.size() + 1);
            var publisher = newsroom.create(id, region + " Daily " + (i / REGIONS.size() + 1), region, i < 3);
            newsroom.publish(id, List.of(draft(), draft(), draft()));
            register(publisher);
        }
        var publishers = List.copyOf(newsroom.all());
        while (!Thread.currentThread().isInterrupted()) {
            try {
                Thread.sleep(properties.demo().interval());
                var publisher = publishers.get(ThreadLocalRandom.current().nextInt(publishers.size()));
                newsroom.publish(publisher.id, List.of(draft()));
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** Registers the publisher with ingestion-service, retrying until it is up. */
    private void register(Publisher publisher) {
        var body = Map.of("id", publisher.id, "name", publisher.name, "region", publisher.region,
                "feedUrl", Rss.feedUrl(properties.baseUrl().toString(), publisher));
        while (true) {
            try {
                ingestion.post().uri("/publishers").body(body).retrieve().toBodilessEntity();
                return;
            } catch (RuntimeException e) {
                log.info("ingestion-service not reachable yet ({}); retrying", e.getMessage());
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private static Newsroom.Draft draft() {
        var random = ThreadLocalRandom.current();
        var category = CATEGORIES.get(random.nextInt(CATEGORIES.size()));
        return new Newsroom.Draft("A " + category + " story #" + random.nextInt(100_000), category, null, null, null);
    }
}
