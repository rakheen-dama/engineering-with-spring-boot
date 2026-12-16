package com.engineeringwithspringboot.newsaggregator.ingestion.rss;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;

/**
 * RSS 2.0 with the JDK's DOM parser. Feeds come from the outside world, so DOCTYPEs (and with them external
 * entities) are refused. Items without a date or an absolute http(s) link are skipped: they can't be placed in a
 * feed or clicked through, and one bad item mustn't stop the rest. An image that isn't an http(s) URL is ignored.
 */
public final class RssParser {

    private static final String ATOM = "http://www.w3.org/2005/Atom";

    private RssParser() {
    }

    public static Feed parse(byte[] xml) {
        try {
            var factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            var document = factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
            String hub = null;
            String self = null;
            var links = document.getElementsByTagNameNS(ATOM, "link");
            for (int i = 0; i < links.getLength(); i++) {
                var link = (Element) links.item(i);
                switch (link.getAttribute("rel")) {
                    case "hub" -> hub = link.getAttribute("href");
                    case "self" -> self = link.getAttribute("href");
                    default -> { }
                }
            }
            var items = new ArrayList<FeedItem>();
            var nodes = document.getElementsByTagName("item");
            for (int i = 0; i < nodes.getLength(); i++) {
                var item = (Element) nodes.item(i);
                var link = text(item, "link");
                var date = date(text(item, "pubDate"));
                if (!web(link) || date == null) {
                    continue;
                }
                var enclosures = item.getElementsByTagName("enclosure");
                String image = null;
                if (enclosures.getLength() > 0) {
                    var enclosure = (Element) enclosures.item(0);
                    if (enclosure.getAttribute("type").startsWith("image/") && web(enclosure.getAttribute("url"))) {
                        image = enclosure.getAttribute("url");
                    }
                }
                items.add(new FeedItem(text(item, "guid"), link, text(item, "title"), text(item, "description"),
                        text(item, "category"), date, image));
            }
            return new Feed(items, hub, self);
        } catch (ParserConfigurationException | SAXException | IOException e) {
            throw new IllegalArgumentException("not an RSS feed: " + e.getMessage(), e);
        }
    }

    /** An absolute http(s) URL with a host. */
    private static boolean web(String url) {
        if (url == null) {
            return false;
        }
        try {
            var uri = new URI(url);
            return uri.getHost() != null && ("http".equalsIgnoreCase(uri.getScheme())
                    || "https".equalsIgnoreCase(uri.getScheme()));
        } catch (URISyntaxException e) {
            return false;
        }
    }

    private static String text(Element parent, String tag) {
        var nodes = parent.getElementsByTagName(tag);
        if (nodes.getLength() == 0) {
            return null;
        }
        var text = nodes.item(0).getTextContent();
        return text == null || text.isBlank() ? null : text.trim();
    }

    private static Instant date(String rfc822) {
        if (rfc822 == null) {
            return null;
        }
        try {
            return ZonedDateTime.parse(rfc822, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
