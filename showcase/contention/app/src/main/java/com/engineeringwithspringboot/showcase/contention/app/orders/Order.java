package com.engineeringwithspringboot.showcase.contention.app.orders;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One checkout, as its buyer sees it.
 *
 * @param status     {@code held}, {@code paid}, {@code released} or {@code expired}; a hold past its deadline
 *                   reads {@code expired} whether or not the sweeper has been by
 * @param seats      what was asked for; the seats themselves may have moved on after a release or an expiry
 * @param serverTime the database's clock when this was read, so a countdown needn't trust the browser's
 */
public record Order(UUID id, long eventId, String eventName, String buyer, String status, Instant expiresAt,
                    List<String> seats, int standing, List<Ticket> tickets, Instant createdAt, Instant finishedAt,
                    Instant serverTime) {

    /** @param seat the seat's label, or null for standing */
    public record Ticket(UUID id, String seat) {
    }

    Order with(List<Ticket> tickets) {
        return new Order(id, eventId, eventName, buyer, status, expiresAt, seats, standing, tickets, createdAt,
                finishedAt, serverTime);
    }
}
