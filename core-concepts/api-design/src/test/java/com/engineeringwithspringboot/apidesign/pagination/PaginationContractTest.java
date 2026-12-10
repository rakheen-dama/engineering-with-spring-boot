package com.engineeringwithspringboot.apidesign.pagination;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.apidesign.ApiDesignTest;
import com.engineeringwithspringboot.apidesign.catalog.Catalog;
import com.engineeringwithspringboot.apidesign.db.Explain;
import com.engineeringwithspringboot.apidesign.support.Api;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 1: a list that can grow is paginated, and paginated so that
 * <ul>
 *   <li>a client walking it while events are added and removed sees every surviving event exactly once,</li>
 *   <li>a page deep in the list costs Postgres no more than the first page (at most limit + 1 rows read),</li>
 *   <li>no client gets more than {@link PageRequest#MAX_LIMIT} rows per request, whatever it asks for.</li>
 * </ul>
 * Each test gets its own venue with 10,000 events, ten to a timestamp (so the id must break ties).
 */
@ApiDesignTest
public abstract class PaginationContractTest {

    static final int EVENTS = 10_000;
    static final int PAGE = 50;

    @Autowired Api api;
    @Autowired JdbcClient jdbc;
    @Autowired Catalog catalog;
    @Autowired Explain explain;
    @Autowired Map<String, EventPager> pagers;

    protected abstract String strategy();

    long venue;

    @BeforeEach
    void aVenueWithTenThousandEvents() {
        venue = catalog.createVenue("Paging venue", null);
        jdbc.sql("""
                INSERT INTO events (venue_id, name, starts_at, created_at)
                SELECT ?, 'Paged ' || n, timestamptz '2027-06-01 20:00+02', timestamptz '2026-01-01' + (n / 10) * interval '1 second'
                FROM generate_series(1, ?) AS n
                """).params(venue, EVENTS).update();
        jdbc.sql("ANALYZE events").update();
    }

    @Test
    void walkingWhileEventsArriveAndLeaveSeesEachSurvivorExactlyOnce() {
        var initial = new HashSet<>(ids());
        var seen = new HashMap<Long, Integer>();
        var deleted = new HashSet<Long>();
        var order = new ArrayList<Long>();

        // The first page is asked for; every later one is the server's own `next` link, followed as is.
        String next = "/events?strategy=%s&venueId=%d&limit=%d".formatted(strategy(), venue, PAGE);
        int pages = 0;
        while (next != null && pages++ < 1_000) {
            var page = api.get(next);
            assertThat(page.status()).as(page.text()).isEqualTo(200);
            for (var item : page.json().get("items")) {
                long id = item.get("id").asLong();
                seen.merge(id, 1, Integer::sum);
                order.add(id);
            }
            // Between two page requests, other users keep working: 3 new events, 1 old one cancelled.
            for (int i = 0; i < 3; i++) catalog.createEvent(venue, "Added while paging", java.time.OffsetDateTime.now());
            order.stream().filter(id -> !deleted.contains(id)).findFirst().ifPresent(id -> {
                jdbc.sql("DELETE FROM events WHERE id = ?").param(id).update();
                deleted.add(id);
            });
            var nextNode = page.json().get("next");
            next = nextNode == null || nextNode.isNull() ? null : nextNode.asString();
        }

        var twice = seen.entrySet().stream().filter(e -> e.getValue() > 1).map(Map.Entry::getKey).toList();
        var survivors = new HashSet<>(initial);
        survivors.removeAll(deleted);
        var missed = survivors.stream().filter(id -> !seen.containsKey(id)).collect(Collectors.toSet());
        assertThat(twice.size()).as("events shown twice over %d pages, e.g. %s", pages, twice.stream().limit(5).toList())
                .isZero();
        assertThat(missed.size()).as("surviving events never shown over %d pages, e.g. %s", pages,
                missed.stream().limit(5).toList()).isZero();
    }

    @Test
    void aDeepPageReadsNoMoreRowsThanTheFirst() {
        var pager = pagers.get(strategy());
        var request = new PageRequest(venue, PAGE, null, null);
        int walked = 0;
        // Walk to the last pages without writes, then ask Postgres what the next page costs.
        while (walked < EVENTS - 2 * PAGE) {
            var rows = explain.statement(pager.query(request)).query(EventSummary.class).list();
            var page = pager.page(request, rows);
            walked += page.items().size();
            if (page.next() == null) break;
            request = parse(page.next());
        }

        var plan = explain.plan(pager.query(request));

        assertThat(plan.rowsRead("events")).as("rows read for the page after %d events: %s", walked, plan)
                .isLessThanOrEqualTo(PAGE + 1);
    }

    @Test
    void noClientGetsMoreThanTheCapInOneRequest() {
        var greedy = api.get("/events?strategy=%s&venueId=%d&limit=100000".formatted(strategy(), venue));
        var unspecified = api.get("/events?strategy=%s&venueId=%d".formatted(strategy(), venue));

        assertThat(greedy.json().get("items").size()).as("rows for limit=100000").isLessThanOrEqualTo(PageRequest.MAX_LIMIT);
        assertThat(unspecified.json().get("items").size()).as("rows with no limit").isLessThanOrEqualTo(PageRequest.MAX_LIMIT);
        assertThat(greedy.body().length).as("response bytes for limit=100000").isLessThan(20_000);
    }

    List<Long> ids() {
        return jdbc.sql("SELECT id FROM events WHERE venue_id = ?").param(venue).query(Long.class).list();
    }

    PageRequest parse(String next) {
        var params = new HashMap<String, String>();
        for (var pair : next.split("&")) {
            var kv = pair.split("=", 2);
            params.put(kv[0], kv[1]);
        }
        return new PageRequest(venue, params.containsKey("limit") ? Integer.valueOf(params.get("limit")) : null,
                params.containsKey("offset") ? Integer.valueOf(params.get("offset")) : null, params.get("cursor"));
    }
}
