package com.engineeringwithspringboot.newsaggregator.publishers;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Renders RSS 2.0. Dates are RFC 822 (RFC 1123 form), which has one-second resolution: items published in one
 * batch share a {@code pubDate} (episode 2). A publisher with a hub advertises it with {@code atom:link rel="hub"}
 * and {@code rel="self"} (W3C WebSub, discovery).
 */
final class Rss {

    private Rss() {
    }

    /** {@code channel} decorates links the way publishers do per channel (utm_source=rss, =websub). */
    static String render(Publisher publisher, List<Item> items, String baseUrl, String channel) {
        var xml = new StringBuilder(4096);
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
                .append("<rss version=\"2.0\" xmlns:atom=\"http://www.w3.org/2005/Atom\">\n<channel>\n")
                .append("  <title>").append(escape(publisher.name)).append("</title>\n")
                .append("  <link>").append(baseUrl).append("/p/").append(publisher.id).append("</link>\n")
                .append("  <description>News from ").append(escape(publisher.name)).append("</description>\n");
        if (publisher.websub) {
            xml.append("  <atom:link rel=\"hub\" href=\"").append(baseUrl).append("/hub\"/>\n")
                    .append("  <atom:link rel=\"self\" href=\"").append(feedUrl(baseUrl, publisher)).append("\"/>\n");
        }
        for (var item : items) {
            xml.append("  <item>\n")
                    .append("    <title>").append(escape(item.title())).append("</title>\n")
                    .append("    <link>").append(escape(articleUrl(baseUrl, publisher, item) + "?utm_source=" + channel
                            + "&utm_medium=feed")).append("</link>\n")
                    .append("    <guid isPermaLink=\"false\">").append(escape(item.guid())).append("</guid>\n")
                    .append("    <pubDate>").append(DateTimeFormatter.RFC_1123_DATE_TIME
                            .format(item.publishedAt().atOffset(ZoneOffset.UTC))).append("</pubDate>\n")
                    .append("    <category>").append(escape(item.category())).append("</category>\n")
                    .append("    <description>").append(escape(item.summary())).append("</description>\n");
            if (item.image() != null) {
                xml.append("    <enclosure url=\"").append(baseUrl).append("/p/").append(publisher.id)
                        .append("/images/").append(item.image()).append("\" type=\"image/jpeg\" length=\"0\"/>\n");
            }
            xml.append("  </item>\n");
        }
        return xml.append("</channel>\n</rss>\n").toString();
    }

    static String feedUrl(String baseUrl, Publisher publisher) {
        return baseUrl + "/p/" + publisher.id + "/rss";
    }

    static String articleUrl(String baseUrl, Publisher publisher, Item item) {
        return baseUrl + "/p/" + publisher.id + "/articles/" + item.slug();
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
