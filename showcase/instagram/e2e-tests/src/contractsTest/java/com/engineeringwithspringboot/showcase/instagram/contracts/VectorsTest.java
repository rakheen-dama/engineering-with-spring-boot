package com.engineeringwithspringboot.showcase.instagram.contracts;

import static com.engineeringwithspringboot.showcase.instagram.contracts.Contracts.json;
import static com.engineeringwithspringboot.showcase.instagram.contracts.Contracts.read;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The test vectors against the rules as the pages word them, written down here once more. */
class VectorsTest {

    static Stream<JsonNode> draftIds() throws IOException { return cases("draft-ids"); }

    static Stream<JsonNode> fingerprints() throws IOException { return cases("fingerprint"); }

    static Stream<JsonNode> variants() throws IOException { return cases("variants"); }

    static Stream<JsonNode> retries() throws IOException { return cases("retries"); }

    static Stream<JsonNode> pages() throws IOException { return cases("pages"); }

    static Stream<JsonNode> newest() throws IOException { return cases("newest"); }

    @ParameterizedTest
    @MethodSource("draftIds")
    void aDraftsIdComesFromThePersonAndTheKey(JsonNode c) throws Exception {
        var hash = ByteBuffer.wrap(sha256((c.get("person").asString() + "\n" + c.get("key").asString()).getBytes(StandardCharsets.UTF_8)));
        long high = hash.getLong() & 0xFFFF_FFFF_FFFF_0FFFL | 0x8000L;
        long low = hash.getLong() & 0x3FFF_FFFF_FFFF_FFFFL | 0x8000_0000_0000_0000L;
        assertThat(new UUID(high, low)).hasToString(c.get("draftId").asString());
        assertThat(UUID.fromString(c.get("draftId").asString()).version()).isEqualTo(8);
        assertThat(c.get("key").asString()).matches("[A-Za-z0-9_-]{16,64}");
    }

    @Test
    void noTwoDraftIdsAreAlike() throws IOException {
        assertThat(cases("draft-ids").map(c -> c.get("draftId").asString()).distinct().count()).isEqualTo(cases("draft-ids").count()).isGreaterThan(3);
    }

    @ParameterizedTest
    @MethodSource("fingerprints")
    void aFilesFingerprint(JsonNode c) throws Exception {
        int size = c.get("sizeBytes").asInt();
        var file = new byte[size];
        for (int i = 0; i < size; i++) {
            file[i] = (byte) ((i * 31L + i / 65_536) % 251);
        }
        int end = Math.min(size, 1 << 20);
        var hashed = ByteBuffer.allocate(20 + 2 * end).put((size + "\n").getBytes(StandardCharsets.US_ASCII)).put(file, 0, end).put(file, size - end, end);
        var bytes = new byte[hashed.flip().remaining()];
        hashed.get(bytes);
        assertThat(HexFormat.of().formatHex(sha256(bytes))).isEqualTo(c.get("fingerprint").asString());
    }

    @ParameterizedTest
    @MethodSource("variants")
    void aPhotosWidths(JsonNode c) {
        boolean turned = c.get("orientation").asInt() >= 5;
        int w = c.get(turned ? "height" : "width").asInt();
        int h = c.get(turned ? "width" : "height").asInt();
        int largest = Math.min(Math.max(2, w / 2 * 2), 1080);
        var expected = new ArrayList<List<Integer>>();
        for (int width : new int[] {320, 640, largest}) {
            if (width == largest || width < largest) {
                expected.add(List.of(width, Math.max(2, (int) Math.floor((double) width * h / w / 2 + 0.5) * 2)));
            }
        }
        var published = new ArrayList<List<Integer>>();
        c.get("published").forEach(p -> published.add(List.of(p.get(0).asInt(), p.get(1).asInt())));
        assertThat(published).isEqualTo(expected.stream().distinct().toList());
    }

    @ParameterizedTest
    @MethodSource("retries")
    void aFailedMessageIsHidden(JsonNode c) {
        int seconds = switch (c.get("received").asInt()) {
            case 1 -> 2;
            case 2 -> 4;
            case 3 -> 8;
            default -> 10;
        };
        assertThat(c.get("hiddenSeconds").asInt()).isEqualTo(seconds);
    }

    /** events.md and ACCEPTANCE.md say how long a message is tried. */
    @Test
    void aMessageIsTriedForHours() throws IOException {
        int tries = json("vectors/retries.json").get("maxReceiveCount").asInt();
        int seconds = 2 + 4 + 8 + (tries - 3) * 10;
        assertThat(read("events.md")).contains("`maxReceiveCount` " + tries, "%d h %d min".formatted(seconds / 3_600, seconds % 3_600 / 60));
    }

    @ParameterizedTest
    @MethodSource("pages")
    void whatAPageHas(JsonNode c) {
        int limit = c.get("limit").asInt();
        var cursor = c.get("cursor").isNull() ? "q" : c.get("cursor").asString();       // after every p
        var merged = new TreeSet<String>(ids(c.get("stored")).headSet(cursor));
        boolean popularKnown = !c.get("popular").isNull();
        if (popularKnown) {
            merged.addAll(ids(c.get("popular")).headSet(cursor));
        }
        var items = newestOf(merged, limit);
        boolean whole = items.size() == limit && items.getLast().compareTo(c.get("floor").asString()) >= 0;
        String missing = popularKnown ? null : "popular-accounts";
        String source = "stored";
        if (popularKnown && !whole) {
            if (c.get("everything").isNull()) {
                missing = "older-posts";
            } else {
                source = "built";
                items = newestOf(ids(c.get("everything")).headSet(cursor), limit);
            }
        }
        boolean end = missing == null && items.size() < limit;

        var page = c.get("page");
        assertThat(strings(page.get("items"))).isEqualTo(items);
        assertThat(page.get("source").asString()).isEqualTo(source);
        assertThat(page.get("partial").asBoolean()).isEqualTo(missing != null);
        assertThat(text(page.get("missing"))).isEqualTo(missing);
        assertThat(text(page.get("nextCursor"))).isEqualTo(end || items.isEmpty() ? null : items.getLast());
    }

    @ParameterizedTest
    @MethodSource("newest")
    void whatThePageDoesWithTheNewest(JsonNode c) {
        var page = c.get("page");
        var has = strings(page.get("posts"));
        var expected = new ArrayList<Object>();
        if (page.get("partial").asBoolean()) {
            expected.add("load-first-page");
        } else if (c.at("/newest/revision").asInt() > page.get("revision").asInt()) {
            expected.add(has.isEmpty() || page.get("atTop").asBoolean() ? "reload" : "say-changed");
        } else {
            int count = 0;
            for (var item : c.at("/newest/items")) {
                var id = item.get(0).asString();
                boolean inReach = page.get("end").asBoolean() || has.stream().anyMatch(mine -> mine.compareTo(id) < 0);
                if (!has.contains(id) && !strings(page.get("hidden")).contains(item.get(1).asString()) && inReach) {
                    count++;
                }
            }
            expected.add(count == 0 ? "nothing" : "say-new");
            if (count > 0) {
                expected.addAll(List.of(count, count == 20));
            }
        }
        var then = new ArrayList<Object>(List.of(c.at("/then/do").asString()));
        if (then.contains("say-new")) {
            then.addAll(List.of(c.at("/then/count").asInt(), c.at("/then/more").asBoolean()));
        }
        assertThat(then).isEqualTo(expected);
    }

    private static List<String> newestOf(Iterable<String> ids, int limit) {
        var sorted = new TreeSet<String>();
        ids.forEach(sorted::add);
        return sorted.descendingSet().stream().limit(limit).toList();
    }

    private static TreeSet<String> ids(JsonNode array) {
        return new TreeSet<>(strings(array));
    }

    private static List<String> strings(JsonNode array) {
        var strings = new ArrayList<String>();
        array.forEach(s -> strings.add(s.asString()));
        return strings;
    }

    private static String text(JsonNode node) {
        return node.isNull() ? null : node.asString();
    }

    private static byte[] sha256(byte[] bytes) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(bytes);
    }

    private static Stream<JsonNode> cases(String file) throws IOException {
        var cases = new ArrayList<JsonNode>();
        json("vectors/" + file + ".json").get("cases").forEach(cases::add);
        assertThat(cases).isNotEmpty();
        return cases.stream();
    }
}
