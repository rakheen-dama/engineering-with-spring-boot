package com.engineeringwithspringboot.newsaggregator.ingestion.article;

import com.engineeringwithspringboot.newsaggregator.ingestion.rss.FeedItem;
import java.net.URI;
import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * ✅ Episode 6. The publisher's {@code <guid>} is the article's identity (RSS 2.0: "a string that uniquely
 * identifies the item"); without one, the link with tracking parameters and the fragment removed, scheme and host
 * in lower case. A known article seen again is an update: a changed headline, summary or image makes a new version.
 */
@Component
@ConditionalOnProperty(name = "ingestion.identity", havingValue = "canonical", matchIfMissing = true)
class CanonicalIdentity implements Identity {

    @Override
    public String key(FeedItem item) {
        return item.guid() != null ? "guid:" + item.guid() : "url:" + clean(item.link());
    }

    @Override
    public String url(FeedItem item) {
        return clean(item.link());
    }

    @Override
    public boolean acceptsCorrections() {
        return true;
    }

    /** The link without utm_* and similar tracking parameters or a fragment; scheme and host in lower case. */
    static String clean(String link) {
        var uri = URI.create(link);
        var query = uri.getRawQuery() == null ? null : Arrays.stream(uri.getRawQuery().split("&"))
                .filter(p -> !p.isEmpty())
                .filter(p -> {
                    var name = p.split("=", 2)[0].toLowerCase(Locale.ROOT);
                    return !name.startsWith("utm_") && !name.equals("fbclid") && !name.equals("gclid");
                })
                .collect(Collectors.joining("&"));
        var path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        // Only the scheme and the host are case-insensitive (RFC 3986): user info and everything else stay as given.
        var authority = (uri.getRawUserInfo() == null ? "" : uri.getRawUserInfo() + "@")
                + uri.getHost().toLowerCase(Locale.ROOT) + (uri.getPort() == -1 ? "" : ":" + uri.getPort());
        return uri.getScheme().toLowerCase(Locale.ROOT) + "://" + authority
                + path + (query == null || query.isEmpty() ? "" : "?" + query);
    }
}
