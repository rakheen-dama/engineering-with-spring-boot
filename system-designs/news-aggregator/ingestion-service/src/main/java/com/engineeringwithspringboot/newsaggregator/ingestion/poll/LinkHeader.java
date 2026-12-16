package com.engineeringwithspringboot.newsaggregator.ingestion.poll;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The {@code hub} and {@code self} targets of HTTP {@code Link} headers (RFC 8288), for WebSub discovery. Parameter
 * values may be quoted strings with commas and semicolons in them; a relation may list several types
 * ({@code rel="hub self"}); targets are resolved against the feed's URL (RFC 3986 section 5.2). A target that
 * isn't a URI is ignored, so a bad header never fails the poll: the feed's own links still count.
 */
record LinkHeader(String hub, String self) {

    /** One link-value: {@code <target>} then its parameters, quoted strings skipped as a whole. */
    private static final Pattern LINK = Pattern.compile(
            "<([^>]*)>((?:\\s*;\\s*[^;,=\\s]+\\s*(?:=\\s*(?:\"(?:[^\"\\\\]|\\\\.)*\"|[^;,\\s]*))?)*)");
    private static final Pattern PARAM = Pattern.compile(
            ";\\s*([^;,=\\s]+)\\s*(?:=\\s*(\"(?:[^\"\\\\]|\\\\.)*\"|[^;,\\s]*))?");

    static LinkHeader parse(List<String> headers, String feedUrl) {
        String hub = null;
        String self = null;
        for (var header : headers) {
            var link = LINK.matcher(header);
            while (link.find()) {
                var target = resolve(feedUrl, link.group(1).trim());
                var param = PARAM.matcher(link.group(2));
                while (target != null && param.find()) {
                    if (!param.group(1).equalsIgnoreCase("rel") || param.group(2) == null) {
                        continue;
                    }
                    var value = param.group(2);
                    if (value.startsWith("\"")) {
                        value = value.substring(1, value.length() - 1);
                    }
                    for (var rel : value.trim().toLowerCase(Locale.ROOT).split("\\s+")) {
                        if (rel.equals("hub")) {
                            hub = target;
                        } else if (rel.equals("self")) {
                            self = target;
                        }
                    }
                }
            }
        }
        return new LinkHeader(hub, self);
    }

    private static String resolve(String base, String target) {
        try {
            return URI.create(base).resolve(target).toString();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
