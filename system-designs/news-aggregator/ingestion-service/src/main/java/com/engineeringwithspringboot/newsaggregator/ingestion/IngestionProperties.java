package com.engineeringwithspringboot.newsaggregator.ingestion;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Every option of this service. The episodes' options default to the fix; the ❌ ones are chosen by name.
 *
 * @param topic where articles go ({@code news.articles})
 * @param scheduler whether the poll loop runs on its own (episode 4's contract drives it with a simulated clock)
 * @param tick how often the poll loop looks for publishers that are due
 * @param fetchTimeout connect and read timeout for every request to a publisher
 */
@ConfigurationProperties("ingestion")
public record IngestionProperties(String topic, long relayIntervalMs, boolean scheduler, Duration tick,
                                  Duration fetchTimeout, Polling polling, Push push, Identity identity,
                                  Thumbnails thumbnails, Egress egress) {

    /** Episode 4: how often each publisher is polled, and whether polls are conditional. */
    public enum PollingOption { FIXED_SLOW, FIXED_FAST, TIERED_CONDITIONAL }

    /**
     * @param slow the source's starting point: every publisher every few hours
     * @param fast every publisher, often, unconditionally
     * @param high tier for publishers with at least {@code highPerDay} items in the last day
     * @param medium tier for at least {@code mediumPerDay}
     * @param low everyone else
     */
    public record Polling(PollingOption option, Duration slow, Duration fast, Duration high, Duration medium,
                          Duration low, int highPerDay, int mediumPerDay) {
    }

    /** Episode 5: what a publisher with a WebSub hub gets. */
    public enum PushOption { PUSH_ONLY, PUSH_FALLBACK }

    /**
     * @param callbackBase the public URL the hub calls (the gateway); {@code /websub/{publisherId}} is appended
     * @param leaseSeconds the lease asked for
     * @param renewBefore renew when the lease ends sooner than this
     * @param fallback how often a publisher with an active push subscription is still polled
     */
    public record Push(PushOption option, URI callbackBase, long leaseSeconds, Duration renewBefore,
                       Duration fallback) {
    }

    /** Episode 6: what makes two sightings the same article. */
    public enum Identity { PER_DISCOVERY, CANONICAL }

    /** Episode 7: who makes the thumbnails, and when. */
    public enum ThumbnailsOption { INLINE, ASYNC }

    /** @param allowedHosts {@code host:port} pairs that may be internal addresses: the publishers stand-in (Egress) */
    public record Egress(List<String> allowedHosts) {
    }

    /** @param mediaUrl media-service, called synchronously by the {@code inline} ❌ option only */
    public record Thumbnails(ThumbnailsOption option, URI mediaUrl, Duration timeout) {
    }
}
