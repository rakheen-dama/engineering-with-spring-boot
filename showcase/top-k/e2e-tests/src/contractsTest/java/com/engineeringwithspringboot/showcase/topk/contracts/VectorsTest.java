package com.engineeringwithspringboot.showcase.topk.contracts;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The vectors against the rules in the contracts, written out once more from their text. */
class VectorsTest {

    private static final DateTimeFormatter MILLIS = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSX").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter HOUR_ID = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HHX").withZone(ZoneOffset.UTC);
    private static final Pattern TIME = Pattern.compile("\\d{4}-\\d\\d-\\d\\dT([01]\\d|2[0-3]):[0-5]\\d:[0-5]\\d(\\.\\d{1,9})?(Z|[+-]\\d\\d:\\d\\d)");
    private static final Duration WEEK = Duration.ofHours(7 * 24);

    private record Span(Instant start, Instant end) {
    }

    // ── windows.md ──

    @Test
    void theBoardAndTheListOfSheets() throws IOException {
        var cases = read("windows").get("cases");
        assertThat(cases).hasSizeGreaterThan(15);
        for (var v : cases) {
            var name = v.get("now").asString() + " " + v.get("zone").asString();
            var zone = ZoneId.of(v.get("zone").asString());
            var now = instant(v.get("now"));
            var today = now.atZone(zone).toLocalDate();
            var month = YearMonth.from(today);
            var minute = now.truncatedTo(ChronoUnit.MINUTES);
            assertThat(span(v.get("last-60-minutes"))).as(name).isEqualTo(new Span(minute.minus(59, ChronoUnit.MINUTES), minute.plus(1, ChronoUnit.MINUTES)));
            assertThat(span(v.get("today"))).as(name).isEqualTo(sheet("day", today.toString(), zone));
            assertThat(span(v.get("this-month"))).as(name).isEqualTo(sheet("month", month.toString(), zone));

            for (var kind : List.of("hour", "day", "month")) {
                var ids = texts(v.get(kind + "s"));
                assertThat(ids).as(name).hasSize(Map.of("hour", 24, "day", 8, "month", 2).get(kind));
                var end = sheet(kind, ids.getFirst(), zone).end();
                assertThat(end).as("%s: the latest full %s is over", name, kind).isBeforeOrEqualTo(now);
                var following = kind.equals("hour") ? end.plus(1, ChronoUnit.HOURS) : kind.equals("day") ? span(v.get("today")).end() : span(v.get("this-month")).end();
                assertThat(following).as("%s: and the next isn't", name).isAfter(now);
                for (int i = 1; i < ids.size(); i++) {
                    assertThat(sheet(kind, ids.get(i), zone).end()).as("%s: no %s is left out", name, kind).isEqualTo(sheet(kind, ids.get(i - 1), zone).start());
                }
            }
        }
    }

    @Test
    void whereALoanBelongs() throws IOException {
        for (var v : read("windows").get("loans")) {
            var zone = ZoneId.of(v.get("zone").asString());
            var loanedAt = instant(v.get("loanedAt"));
            assertThat(instant(v.get("minute"))).isEqualTo(loanedAt.truncatedTo(ChronoUnit.MINUTES));
            for (var kind : List.of("hour", "day", "month")) {
                assertThat(v.get(kind).asString()).as(v.toString()).isEqualTo(id(kind, loanedAt, zone));
                assertInside(sheet(kind, v.get(kind).asString(), zone), loanedAt);
            }
        }
    }

    @Test
    void sheetsAndHowLongTheyAreOpen() throws IOException {
        for (var v : read("windows").get("sheets")) {
            var zone = ZoneId.of(v.get("zone").asString());
            var span = sheet(v.get("kind").asString(), v.get("id").asString(), zone);
            assertThat(new Span(instant(v.get("start")), instant(v.get("end")))).as(v.toString()).isEqualTo(span);
            var until = span.end().plus(WEEK);
            assertThat(instant(v.get("openUntil"))).as(v.toString()).isEqualTo(until);
            assertThat(v.get("openUntilDay").asString()).as(v.toString()).isEqualTo(until.minusMillis(1).atZone(zone).toLocalDate().toString());
            assertThat(instant(v.get("finalFrom"))).as(v.toString()).isEqualTo(until.plus(5, ChronoUnit.MINUTES));
        }
        for (var v : read("windows").get("later")) {
            var zone = ZoneId.of(v.get("zone").asString());
            var loanedAt = instant(v.get("loanedAt"));
            var later = List.of("hour", "day", "month").stream()
                    .filter(kind -> !instant(v.get("receivedAt")).isBefore(sheet(kind, id(kind, loanedAt, zone), zone).end())).toList();
            assertThat(texts(v.get("laterFor"))).as(v.toString()).isEqualTo(later);
        }
    }

    @Test
    void zones() throws IOException {
        for (var v : read("windows").get("zones")) {
            assertThat(taken(v.get("zone").asString())).as(v.toString()).isEqualTo(v.get("taken").asBoolean());
        }
    }

    private static boolean taken(String name) {
        try {
            var rules = ZoneId.of(name).getRules();
            var from = Instant.parse("2020-01-01T00:00:00Z");
            boolean whole = rules.getOffset(from).getTotalSeconds() % 3600 == 0;
            for (var next = rules.nextTransition(from); next != null && next.getInstant().isBefore(Instant.parse("2040-01-01T00:00:00Z"));
                    next = rules.nextTransition(next.getInstant())) {
                whole &= next.getOffsetAfter().getTotalSeconds() % 3600 == 0;
            }
            return whole;
        } catch (DateTimeException e) {
            return false;
        }
    }

    private static Span sheet(String kind, String id, ZoneId zone) {
        return switch (kind) {
            case "hour" -> {
                var start = OffsetDateTime.parse(id.replace("Z", ":00:00Z")).toInstant();
                yield new Span(start, start.plus(1, ChronoUnit.HOURS));
            }
            case "day" -> {
                var day = LocalDate.parse(id);
                yield new Span(day.atStartOfDay(zone).toInstant(), day.plusDays(1).atStartOfDay(zone).toInstant());
            }
            default -> {
                var first = YearMonth.parse(id).atDay(1);
                yield new Span(first.atStartOfDay(zone).toInstant(), first.plusMonths(1).atStartOfDay(zone).toInstant());
            }
        };
    }

    private static String id(String kind, Instant at, ZoneId zone) {
        var date = at.atZone(zone).toLocalDate();
        return switch (kind) {
            case "hour" -> HOUR_ID.format(at);
            case "day" -> date.toString();
            default -> YearMonth.from(date).toString();
        };
    }

    private static void assertInside(Span span, Instant at) {
        assertThat(at).isAfterOrEqualTo(span.start()).isBefore(span.end());
    }

    // ── handing in, passes ──

    @Test
    void whenALoanMayHaveBeenLent() throws IOException {
        var schema = "{\"type\": \"string\", \"pattern\": \"" + TIME.pattern().replace("\\", "\\\\") + "\"}";
        assertThat(ContractsTest.errors(schema, "\"2026-12-30T13:58:20Z\"")).isEmpty();
        for (var v : read("handing-in").get("times")) {
            var name = v.get("name").asString();
            var code = judge(instant(v.get("receivedAt")), v.get("loanedAt").asString());
            assertThat(text(v.get("code"))).as(name).isEqualTo(code);
            assertThat(v.get("answer").asInt()).as(name).isEqualTo(code == null ? 202 : code.equals("invalid-request") ? 400 : 422);
            assertThat(text(v.get("kept"))).as(name).isEqualTo(code == null
                    ? MILLIS.format(OffsetDateTime.parse(v.get("loanedAt").asString()).toInstant().truncatedTo(ChronoUnit.MILLIS)) : null);
        }
        for (var v : read("handing-in").get("mixed")) {
            var refused = new ArrayList<Integer>();
            String first = null;
            for (int i = 0; i < v.get("loanedAt").size(); i++) {
                var code = judge(instant(v.get("receivedAt")), v.get("loanedAt").get(i).asString());
                if (code != null) {
                    refused.add(i);
                    first = first == null ? code : first;
                }
            }
            assertThat(v.get("code").asString()).isEqualTo(first);
            assertThat(v.get("refused").toString()).isEqualTo(refused.toString().replace(" ", ""));
        }
        for (var v : read("handing-in").get("titleIds")) {
            assertThat(Pattern.matches("[A-Za-z0-9][A-Za-z0-9_.:-]{0,63}", v.get("titleId").asString())).as(v.toString()).isEqualTo(v.get("taken").asBoolean());
        }
    }

    private static String judge(Instant receivedAt, String sent) {
        if (!TIME.matcher(sent).matches()) {
            return "invalid-request";
        }
        try {
            var loanedAt = OffsetDateTime.parse(sent).toInstant().truncatedTo(ChronoUnit.MILLIS);
            return loanedAt.isBefore(receivedAt.minus(WEEK)) ? "too-old" : loanedAt.isAfter(receivedAt.plusSeconds(60)) ? "clock-ahead" : null;
        } catch (DateTimeException e) {
            return "invalid-request";
        }
    }

    @Test
    void whatARequestIsKnownBy() throws Exception {
        var keys = new HashSet<String>();
        for (var v : read("handing-in").get("requestKeys")) {
            var digest = MessageDigest.getInstance("SHA-256");
            for (var loan : v.get("loans")) {
                digest.update((loan.get("titleId").asString() + "\0" + loan.get("loanedAt").asString() + "\1").getBytes(StandardCharsets.UTF_8));
            }
            var key = v.get("deskId").asString() + ":" + v.get("idempotencyKey").asString() + ":" + HexFormat.of().formatHex(digest.digest(), 0, 16);
            assertThat(v.get("requestKey").asString()).isEqualTo(key);
            assertThat(keys.add(key)).as("another desk, key or order is another request").isTrue();
        }
    }

    @Test
    void passes() throws Exception {
        var vectors = read("passes");
        var key = vectors.get("key").asString();
        for (var v : vectors.get("passes")) {
            assertThat(v.get("pass").asString()).isEqualTo(pass(key, v.get("deskId").asString()));
        }
        for (var v : vectors.get("cases")) {
            var name = v.get("name").asString();
            var header = text(v.get("header"));
            var code = "pass-invalid";
            if (header != null && header.toLowerCase(Locale.ROOT).startsWith("bearer ")) {
                var pass = header.substring(7);
                var desk = pass.contains(".") ? pass.substring(0, pass.indexOf('.')) : "";
                if (desk.matches("[a-z0-9][a-z0-9-]{0,31}") && pass(key, desk).equals(pass)) {
                    code = desk.equals("desk-13") ? "desk-blocked" : null;
                }
            }
            assertThat(text(v.get("code"))).as(name).isEqualTo(code);
            assertThat(v.get("answer").asInt()).as(name).isEqualTo(code == null ? 202 : code.equals("desk-blocked") ? 403 : 401);
        }
        var good = pass(key, "desk-01");
        var changed = vectors.get("cases").get(6).get("header").asString().substring(7);
        assertThat(changed).isNotEqualTo(good);
        assertThat(Base64.getUrlDecoder().decode(changed.substring(8))).as("why passes are compared as text")
                .isEqualTo(Base64.getUrlDecoder().decode(good.substring(8)));
    }

    private static String pass(String key, String desk) throws GeneralSecurityException {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return desk + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(("desk-pass:v1:" + desk).getBytes(StandardCharsets.UTF_8)));
    }

    // ── counting.md ──

    @Test
    void whichShard() throws IOException {
        var vectors = read("shards");
        for (var v : vectors.get("titles")) {
            assertThat(partition(v.get("titleId").asString())).as(v.toString()).isEqualTo(v.get("partition").asInt());
        }
        var catalogue = new int[4];
        ContractsTest.read("data/opening.csv").lines().skip(1).forEach(l -> catalogue[partition(l.split(",")[0])]++);
        assertThat(vectors.get("catalogue").toString()).isEqualTo(Arrays.toString(catalogue).replace(" ", ""));
    }

    /** Kafka's murmur2 ({@code org.apache.kafka.common.utils.Utils}), as its producer uses it for keys. */
    private static int partition(String titleId) {
        var data = titleId.getBytes(StandardCharsets.UTF_8);
        int m = 0x5bd1e995;
        int h = 0x9747b28c ^ data.length;
        int i = 0;
        for (; i + 4 <= data.length; i += 4) {
            int k = (data[i] & 0xff) | (data[i + 1] & 0xff) << 8 | (data[i + 2] & 0xff) << 16 | (data[i + 3] & 0xff) << 24;
            k *= m;
            k ^= k >>> 24;
            h = h * m ^ k * m;
        }
        if (i < data.length) {
            for (int j = data.length - 1; j >= i; j--) {
                h ^= (data[j] & 0xff) << 8 * (j - i);
            }
            h *= m;
        }
        h ^= h >>> 13;
        h *= m;
        h ^= h >>> 15;
        return (h & 0x7fffffff) % 4;
    }

    @Test
    void merging() throws IOException {
        for (var v : read("merge").get("cases")) {
            var name = v.get("name").asString();
            record Row(String titleId, long loans, int shard) {
            }
            var rows = new ArrayList<Row>();
            for (int s = 0; s < v.get("shards").size(); s++) {
                for (var row : v.get("shards").get(s)) {
                    rows.add(new Row(row.get(0).asString(), row.get(1).asLong(), s));
                }
            }
            rows.sort((a, b) -> a.loans() != b.loans() ? Long.compare(b.loans(), a.loans())
                    : Arrays.compareUnsigned(a.titleId().getBytes(StandardCharsets.UTF_8), b.titleId().getBytes(StandardCharsets.UTF_8)));
            var kept = rows.subList(0, Math.min(rows.size(), v.get("keep").asInt()));
            var expected = new ArrayList<String>();
            v.get("merged").forEach(row -> expected.add(row.get(0).asString() + "=" + row.get(1).asLong()));
            assertThat(kept.stream().map(r -> r.titleId() + "=" + r.loans())).as(name).containsExactlyElementsOf(expected);
            var byShard = new int[v.get("shards").size()];
            kept.stream().limit(10).forEach(r -> byShard[r.shard()]++);
            assertThat(v.get("firstTenByShard").toString()).as(name).isEqualTo(Arrays.toString(byShard).replace(" ", ""));
        }
    }

    @Test
    void requestsCountOnce() throws IOException {
        for (var v : read("counting").get("requests")) {
            var name = v.get("name").asString();
            var claimed = new HashMap<String, String>();
            var counts = new TreeMap<String, Long>();
            long position = 0;
            long repeats = 0;
            var results = new ArrayList<String>();
            for (var flush : v.get("flushes")) {
                if (flush.get("from").asLong() != position) {
                    results.add("ROLLED_BACK");
                    continue;
                }
                for (var part : flush.get("copies")) {
                    var copy = part.get("copy").asString();
                    var known = claimed.putIfAbsent(part.get("requestKey").asString(), copy);
                    if (known == null || known.equals(copy)) {
                        part.get("loans").forEach(l -> counts.merge(l.get(0).asString(), l.get(1).asLong(), Long::sum));
                    } else if (part.get("first").asBoolean()) {
                        repeats++;
                    }
                }
                position = flush.get("to").asLong();
                results.add("WRITTEN");
            }
            assertThat(texts(v.get("results"))).as(name).isEqualTo(results);
            assertThat(counts(v.get("counts"))).as(name).isEqualTo(counts);
            assertThat(v.get("loans").asLong()).as(name).isEqualTo(counts.values().stream().mapToLong(Long::longValue).sum());
            assertThat(v.get("repeats").asLong()).as(name).isEqualTo(repeats);
            assertThat(v.get("position").asLong()).as(name).isEqualTo(position);
        }
    }

    /** With a running sum, as counting.md has it: add what comes in, take away what leaves. */
    @Test
    void theLast60Minutes() throws IOException {
        for (var v : read("counting").get("window")) {
            var name = v.get("name").asString();
            long at = v.get("minute").asLong();
            var rows = new HashMap<Long, Map<String, Long>>();
            var sum = new TreeMap<String, Long>();
            for (var step : v.get("steps")) {
                if (step.has("count")) {
                    for (var loan : step.get("count")) {
                        var title = loan.get(0).asString();
                        long minute = loan.get(1).asLong();
                        if (minute >= at - 59) {
                            rows.computeIfAbsent(minute, m -> new HashMap<>()).merge(title, loan.get(2).asLong(), Long::sum);
                            if (minute <= at) {
                                sum.merge(title, loan.get(2).asLong(), Long::sum);
                            }
                        }
                    }
                }
                for (long to = step.has("moveTo") ? step.get("moveTo").asLong() : at; at < to; at++) {
                    rows.getOrDefault(at + 1, Map.of()).forEach((title, n) -> sum.merge(title, n, Long::sum));
                    rows.getOrDefault(at - 59, Map.of()).forEach((title, n) -> sum.merge(title, -n, Long::sum));
                }
            }
            sum.values().removeIf(n -> n == 0);
            assertThat(counts(v.get("titles"))).as(name).isEqualTo(sum);
            assertThat(List.of(v.get("from").asLong(), v.get("to").asLong())).as(name).isEqualTo(List.of(at - 59, at));
        }
    }

    @Test
    void marks() throws IOException {
        for (var v : read("counting").get("marks")) {
            var name = v.get("name").asString();
            long[] question = null;
            Long mark = null;
            for (var step : v.get("steps")) {
                if (step.has("ask")) {
                    assertThat(step.get("asked").asBoolean()).as(name).isEqualTo(question == null);
                    question = question == null ? new long[] {step.get("ask").asLong() - 250, step.get("end").asLong()} : question;
                } else {
                    if (question != null && step.get("written").asLong() >= question[1]) {
                        mark = mark == null ? question[0] : Math.max(mark, question[0]);
                        question = null;
                    }
                    assertThat(step.get("mark").isNull() ? null : step.get("mark").asLong()).as(name).isEqualTo(mark);
                }
            }
        }
    }

    @Test
    void whereToGoOn() throws IOException {
        for (var v : read("counting").get("starts")) {
            var name = v.get("name").asString();
            var topic = v.get("topic");
            boolean first = v.get("stored").isNull();
            long position = first ? 0 : v.get("stored").get("position").asLong();
            long earliest = topic.get("earliest").asLong();
            long end = topic.get("end").asLong();
            String gap = null;
            long goOn = position;
            if (!first && !v.get("stored").get("topicId").equals(topic.get("topicId"))) {
                goOn = earliest;
                gap = "topic-recreated " + position + " null";
            } else if (position < earliest) {
                goOn = earliest;
                gap = "records-expired " + position + " " + earliest;
            } else if (position > end) {
                goOn = end;
                gap = "log-shorter " + end + " " + position;
            }
            assertThat(v.get("goOnAt").asLong()).as(name).isEqualTo(goOn);
            var noted = v.get("gap");
            assertThat(noted.isNull() ? null : noted.get("reason").asString() + " " + noted.get("fromOffset") + " " + noted.get("toOffset")).as(name).isEqualTo(gap);
        }
    }

    @Test
    void sheetsGoOutAgainAndTheirStatus() throws IOException {
        for (var v : read("counting").get("resend")) {
            var was = v.get("published");
            boolean send = was.isNull() || was.get("sentSecondsAgo").asInt() >= 600
                    || List.of("loans", "cameInLater", "status").stream().anyMatch(field -> !was.get(field).equals(v.get("now").get(field)));
            assertThat(v.get("send").asBoolean()).as(v.get("name").asString()).isEqualTo(send);
        }
        for (var v : read("counting").get("statuses")) {
            long start = v.get("start").asLong();
            long end = v.get("end").asLong();
            boolean missing = false;
            for (var gap : v.get("missing")) {
                missing |= gap.get(0).asLong() < end && gap.get(1).asLong() > start;
            }
            assertThat(v.get("status").asString()).as(v.get("name").asString())
                    .isEqualTo(missing ? "incomplete" : v.get("countedUpTo").asLong() >= end + 7 * 86_400 + 300 ? "final" : "open");
        }
    }

    // ── redis.md, "Scripts" ──

    @Test
    void redis() throws IOException {
        for (var v : read("redis").get("cases")) {
            var name = v.get("name").asString();
            Long held = null;
            boolean full = false;
            var fills = new HashSet<String>();
            for (var step : v.get("steps")) {
                long revision = step.has("revision") ? step.get("revision").asLong() : 0;
                boolean done = true;
                switch (step.get("run").asString()) {
                    case "keep" -> {
                        done = held == null || held < revision;
                        held = done ? Long.valueOf(revision) : held;
                    }
                    case "drop" -> {
                        done = held != null && held <= revision;
                        held = done ? null : held;
                    }
                    case "begin" -> fills.add(step.get("fill").asString());
                    case "finish" -> {
                        done = fills.remove(step.get("fill").asString());
                        full |= done;
                    }
                    default -> {
                        held = null;
                        full = false;
                        fills.clear();
                    }
                }
                if (step.has("done")) {
                    assertThat(step.get("done").asBoolean()).as("%s: %s", name, step).isEqualTo(done);
                }
            }
            assertThat(v.get("revision").isNull() ? null : v.get("revision").asLong()).as(name).isEqualTo(held);
            assertThat(v.get("full").asBoolean()).as(name).isEqualTo(full);
        }
    }

    // ── freshness.md ──

    @Test
    void statesAndTheirLines() throws IOException {
        for (var v : read("freshness").get("cases")) {
            var name = v.get("name").asString();
            var server = instant(v.get("serverTime"));
            var upTo = instant(v.get("countedUpTo"));
            var age = Duration.between(upTo, server);
            var ten = Duration.ofSeconds(10);
            var state = Duration.between(instant(v.get("computedAt")), server).compareTo(ten) > 0 ? "stopped" : age.compareTo(ten) <= 0 ? "live" : "catching-up";
            assertThat(v.get("state").asString()).as(name).isEqualTo(state);
            var at = clock(upTo, server, v);
            long seconds = Math.max(1, (age.toMillis() + 999) / 1000);
            long waiting = v.get("waiting").asLong();
            long about = waiting >= 1000 ? (waiting + 50) / 100 * 100 : waiting >= 100 ? (waiting + 5) / 10 * 10 : waiting;
            var line = switch (state) {
                case "live" -> "Every loan handed in up to " + seconds + (seconds == 1 ? " second" : " seconds") + " ago is counted";
                case "catching-up" -> "Counted up to " + at
                        + (waiting == 0 ? "" : "; about " + String.format(Locale.ROOT, "%,d", about) + (waiting == 1 ? " loan" : " loans") + " waiting");
                default -> "Counting has stopped. Figures as of " + at;
            };
            assertThat(v.get("text").asString()).as(name).isEqualTo(line);
        }
        for (var v : read("freshness").get("offline")) {
            assertThat(v.get("text").asString()).isEqualTo("Can't reach the board. Figures from " + clock(instant(v.get("countedUpTo")), instant(v.get("serverTime")), v));
        }
    }

    private static String clock(Instant at, Instant server, JsonNode v) {
        var zone = ZoneId.of(v.get("zone").asString());
        var sameDay = at.atZone(zone).toLocalDate().equals(server.atZone(zone).toLocalDate());
        return DateTimeFormatter.ofPattern(sameDay ? "HH:mm:ss" : "HH:mm:ss 'on' d MMMM", Locale.UK).format(at.atZone(zone));
    }

    // ── reading them ──

    private static Span span(JsonNode node) {
        return new Span(instant(node.get(0)), instant(node.get(1)));
    }

    private static Instant instant(JsonNode node) {
        var at = Instant.parse(node.asString());
        assertThat(MILLIS.format(at)).as("times are written with three digits").isEqualTo(node.asString());
        return at;
    }

    private static Map<String, Long> counts(JsonNode node) {
        var counts = new TreeMap<String, Long>();
        node.properties().forEach(e -> counts.put(e.getKey(), e.getValue().asLong()));
        return counts;
    }

    private static List<String> texts(JsonNode list) {
        var texts = new ArrayList<String>();
        list.forEach(t -> texts.add(t.asString()));
        return texts;
    }

    private static String text(JsonNode node) {
        return node.isNull() ? null : node.asString();
    }

    private static JsonNode read(String vectors) throws IOException {
        return JsonMapper.builder().build().readTree(ContractsTest.read("vectors/" + vectors + ".json"));
    }
}
