package com.engineeringwithspringboot.apidesign.pagination;

import com.engineeringwithspringboot.apidesign.errors.ApiException;
import com.engineeringwithspringboot.apidesign.db.Explain;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /events?strategy=cursor&venueId=7&limit=20}: the events list, newest first. Public.
 * The response's {@code next} is the query string for the following page; the client sends it back as is.
 */
@RestController
class EventsController {

    private final Map<String, EventPager> pagers;
    private final Explain explain;

    EventsController(Map<String, EventPager> pagers, Explain explain) {
        this.pagers = pagers;
        this.explain = explain;
    }

    @GetMapping("/events")
    Page list(@RequestParam(defaultValue = "cursor") String strategy,
              @RequestParam(required = false) Long venueId,
              @RequestParam(required = false) Integer limit,
              @RequestParam(required = false) Integer offset,
              @RequestParam(required = false) String cursor) {
        var pager = pagers.get(strategy);
        if (pager == null) throw ApiException.badRequest("UNKNOWN_STRATEGY", "Unknown strategy: " + strategy);
        var request = new PageRequest(venueId, limit, offset, cursor);
        var rows = explain.statement(pager.query(request)).query(EventSummary.class).list();
        return pager.page(request, rows);
    }
}
