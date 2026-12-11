package com.engineeringwithspringboot.cassandra.tickets;

import static com.engineeringwithspringboot.cassandra.web.Strategies.pick;

import com.engineeringwithspringboot.cassandra.support.Nodes;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/** Episodes 8 and 8b. */
@RestController
@RequestMapping("/events/{eventId}")
class TicketController {

    /** What a load did: requests sent, rows, and how many requests Cassandra warned about. */
    record Loaded(int requests, int rows, long warned, Map<String, Long> coordinators) {
    }

    private final Map<String, TicketBrowsing> browsing;
    private final Map<String, TicketLoader> loaders;

    TicketController(Map<String, TicketBrowsing> browsing, Map<String, TicketLoader> loaders) {
        this.browsing = browsing;
        this.loaders = loaders;
    }

    @PostMapping("/tickets")
    void list(@PathVariable long eventId, @RequestParam(defaultValue = "section-summary") String strategy,
              @RequestBody List<Ticket> tickets) {
        pick(browsing, strategy).list(eventId, tickets);
    }

    @PostMapping("/sections/{sectionId}/seats/{seatId}/sell")
    void sell(@PathVariable long eventId, @PathVariable int sectionId, @PathVariable int seatId,
              @RequestParam(defaultValue = "section-summary") String strategy) {
        pick(browsing, strategy).sell(eventId, sectionId, seatId);
    }

    @GetMapping("/venue")
    List<SectionSummary> venue(@PathVariable long eventId, @RequestParam(defaultValue = "section-summary") String strategy) {
        return pick(browsing, strategy).venue(eventId);
    }

    @GetMapping("/sections/{sectionId}")
    List<Ticket> section(@PathVariable long eventId, @PathVariable int sectionId,
                         @RequestParam(defaultValue = "section-summary") String strategy) {
        return pick(browsing, strategy).section(eventId, sectionId);
    }

    /** Episode 8b: load tickets into {@code tickets_by_section} with {@code ?strategy=unlogged-batch|token-aware}. */
    @PostMapping("/load")
    Loaded load(@PathVariable long eventId, @RequestParam(defaultValue = "token-aware") String strategy,
                @RequestBody List<Ticket> tickets) {
        var sent = pick(loaders, strategy).load(eventId, tickets);
        return new Loaded(sent.size(), tickets.size(),
                sent.stream().filter(s -> !s.execution().getWarnings().isEmpty()).count(),
                sent.stream().collect(java.util.stream.Collectors.groupingBy(
                        s -> Nodes.nameOf(s.execution().getCoordinator()), java.util.TreeMap::new,
                        java.util.stream.Collectors.counting())));
    }
}
