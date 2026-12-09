package com.engineeringwithspringboot.timescaledb.lookup;

import static com.engineeringwithspringboot.timescaledb.web.Strategies.pick;

import com.engineeringwithspringboot.timescaledb.cardinality.RequestLayout;
import com.engineeringwithspringboot.timescaledb.db.Columnstore;
import com.engineeringwithspringboot.timescaledb.db.Explain;
import com.engineeringwithspringboot.timescaledb.db.Plan;
import com.engineeringwithspringboot.timescaledb.db.Timescale;
import com.engineeringwithspringboot.timescaledb.fleet.Fleet;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

/** Episodes 3 and 4: the requests measurement. */
@RestController
@RequestMapping("/requests")
class RequestsController {

    record Layout(long rows, long batches, double rowsPerBatch, long bytes) {
    }

    record Request(OffsetDateTime time, String host, String requestId, double latencyMs) {
    }

    private final Map<String, RequestLayout> layouts;
    private final Map<String, RequestLookup> lookups;
    private final Fleet fleet;
    private final Columnstore columnstore;
    private final Timescale timescale;
    private final Explain explain;

    RequestsController(Map<String, RequestLayout> layouts, Map<String, RequestLookup> lookups, Fleet fleet,
                       Columnstore columnstore, Timescale timescale, Explain explain) {
        this.layouts = layouts;
        this.lookups = lookups;
        this.fleet = fleet;
        this.columnstore = columnstore;
        this.timescale = timescale;
        this.explain = explain;
    }

    /** {@code curl -XPUT localhost:8080/requests/reset}: two days of 6 hosts every 10 s in every table, sealed. */
    @PutMapping("/reset")
    void reset() {
        var tables = new TreeSet<String>();
        layouts.values().forEach(l -> tables.add(l.table()));
        lookups.values().forEach(l -> tables.add(l.table()));
        for (var table : tables) {
            fleet.loadRequests(table, Fleet.START, Fleet.START.plusDays(2), Duration.ofSeconds(10), 6);
            columnstore.convert(table, Fleet.START.plusDays(2));
        }
    }

    /** {@code curl 'localhost:8080/requests/layout?strategy=segment-by-request'} */
    @GetMapping("/layout")
    Layout layout(@RequestParam String strategy) {
        var table = pick(layouts, strategy).table();
        var batches = timescale.batches(table);
        return new Layout(batches.rows(), batches.batches(), batches.rowsPerBatch(), timescale.size(table));
    }

    /** {@code curl 'localhost:8080/requests/id?host=3&at=2026-01-09T05:00:00Z'}: the id a host's request had. */
    @GetMapping("/id")
    String id(@RequestParam int host, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime at) {
        return fleet.requestId(at, host);
    }

    @GetMapping("/{requestId}")
    List<Request> find(@PathVariable String requestId, @RequestParam String strategy,
                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to) {
        return explain.statement(pick(lookups, strategy).byId(requestId, from, to)).query(Request.class).list();
    }

    /** The same lookup under EXPLAIN ANALYZE: how many batches it decompressed. */
    @GetMapping("/{requestId}/plan")
    Plan plan(@PathVariable String requestId, @RequestParam String strategy,
              @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
              @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to) {
        return explain.plan(pick(lookups, strategy).byId(requestId, from, to));
    }
}
