package com.engineeringwithspringboot.showcase.scalingreads.app;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param instance          this instance's name, shown with every page it built
 * @param cacheTtl          how long a finished page may be kept (each time ±10%); at least {@link #SHORTEST_TTL}
 * @param readTurns         how many reads may be at the database at once, per instance; fewer than the pool has
 *                          connections, so that writes, the sweeper and the health check always find one
 * @param waitingRoom       how many requests may be waiting for the database at once, per instance; fewer than
 *                          {@code api.max-concurrent-requests}, so that cached pages always find a way through
 * @param demoData          fill an empty shop with 2,000 products and 60,000 reviews
 * @param environment       shown in the UI's top bar: {@code local} or {@code k3d}
 * @param jaegerUrl         the trace viewer the UI links trace ids to
 * @param lessonUrl         the lesson module this app is the final version of
 * @param visitorsUrl       the demo visitors; blank in production: the demo route then doesn't exist
 * @param visitorsHealthUrl the demo visitors' actuator
 */
@ConfigurationProperties("thistlewick")
public record ThistlewickProperties(String instance, Duration cacheTtl, int readTurns, int waitingRoom, boolean demoData,
                                    String environment, String jaegerUrl, String lessonUrl, String visitorsUrl,
                                    URI visitorsHealthUrl) {

    /**
     * A mark lives as long as a page and has to outlive every rebuild that began before it, or an old page could be
     * stored after it is gone. The longest rebuild takes about 5 s.
     */
    public static final Duration SHORTEST_TTL = Duration.ofSeconds(30);

    public ThistlewickProperties {
        if (cacheTtl.compareTo(SHORTEST_TTL) < 0) {
            throw new IllegalArgumentException("CACHE_TTL is " + cacheTtl + "; it must be at least " + SHORTEST_TTL);
        }
    }

    public boolean demoVisitors() {
        return visitorsUrl != null && !visitorsUrl.isBlank();
    }
}
