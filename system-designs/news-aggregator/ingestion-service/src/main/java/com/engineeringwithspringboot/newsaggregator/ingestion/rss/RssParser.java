package com.engineeringwithspringboot.newsaggregator.ingestion.rss;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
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
 * Every field is bounded (long text cut, a long link or guid skips the item), so no article becomes an event bigger
 * than Kafka takes: one such event would hold up every article behind it in the outbox. Dates are RFC 822 as RSS
 * allows them: two- or four-digit years, a zone name (GMT, EST, ...) or a numeric offset.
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
            // The channel's own atom:links (WebSub discovery); an item may carry links of its own, which aren't these.
            var channels = document.getElementsByTagName("channel");
            var children = channels.getLength() == 0 ? null : channels.item(0).getChildNodes();
            for (int i = 0; children != null && i < children.getLength(); i++) {
                if (children.item(i) instanceof Element link && ATOM.equals(link.getNamespaceURI())
                        && "link".equals(link.getLocalName())) {
                    switch (link.getAttribute("rel")) {
                        case "hub" -> hub = link.getAttribute("href");
                        case "self" -> self = link.getAttribute("href");
                        default -> { }
                    }
                }
            }
            var items = new ArrayList<FeedItem>();
            var nodes = document.getElementsByTagName("item");
            for (int i = 0; i < nodes.getLength(); i++) {
                var item = (Element) nodes.item(i);
                var link = text(item, "link");
                var guid = text(item, "guid");
                var date = Rfc822.parse(text(item, "pubDate"));
                if (!web(link) || date == null || guid != null && guid.length() > MAX_GUID) {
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
                items.add(new FeedItem(guid, link, cut(text(item, "title"), MAX_TITLE),
                        cut(text(item, "description"), MAX_SUMMARY), cut(text(item, "category"), MAX_CATEGORY), date,
                        image));
            }
            return new Feed(items, hub, self);
        } catch (ParserConfigurationException | SAXException | IOException e) {
            throw new IllegalArgumentException("not an RSS feed: " + e.getMessage(), e);
        }
    }

    static final int MAX_TITLE = 300;
    static final int MAX_SUMMARY = 1_000;
    static final int MAX_CATEGORY = 64;
    static final int MAX_URL = 2_048;
    static final int MAX_GUID = 512;

    private static String cut(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }

    /** An absolute http(s) URL with a host, no longer than {@link #MAX_URL}. */
    private static boolean web(String url) {
        if (url == null || url.length() > MAX_URL) {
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
}
