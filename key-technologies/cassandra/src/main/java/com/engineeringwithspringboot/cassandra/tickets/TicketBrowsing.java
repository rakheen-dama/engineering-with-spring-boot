package com.engineeringwithspringboot.cassandra.tickets;

import java.util.List;

/**
 * Episode 8: Ticketmaster's seat browsing. Most visitors look at the venue map, some open a section, few buy.
 * Browsing can be a little stale (a seat sold a second ago may still show); checkout checks the seat for real
 * (episode 6). Reads are at ONE; writes at QUORUM, which with two copies is both.
 */
public interface TicketBrowsing {

    /** Puts an event's tickets on sale. */
    void list(long eventId, List<Ticket> tickets);

    /** A seat is sold: it leaves the listings. */
    void sell(long eventId, int sectionId, int seatId);

    /** The venue map: every section with seats left, in section order. */
    List<SectionSummary> venue(long eventId);

    /** One section's seats still for sale, in seat order. */
    List<Ticket> section(long eventId, int sectionId);
}
