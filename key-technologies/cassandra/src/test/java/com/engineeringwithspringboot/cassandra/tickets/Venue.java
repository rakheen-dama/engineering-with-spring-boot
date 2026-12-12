package com.engineeringwithspringboot.cassandra.tickets;

import java.util.ArrayList;
import java.util.List;

/** A stadium: 40 sections of 250 seats. Prices rise toward the stage and vary seat by seat. */
final class Venue {

    static final int SECTIONS = 40, SEATS = 250;

    /** Every ticket, listed seat number first: row 1 of every section, then row 2, as a venue's file might be. */
    static List<Ticket> tickets() {
        var tickets = new ArrayList<Ticket>();
        for (int seat = 1; seat <= SEATS; seat++) {
            for (int section = 1; section <= SECTIONS; section++) {
                tickets.add(new Ticket(section, seat, 40 + section * 3 + (seat * 7) % 23));
            }
        }
        return tickets;
    }

    private Venue() {
    }
}
