package com.engineeringwithspringboot.dynamodb.tickets;

/** Episode 5: sell one seat of an event to a buyer, never more seats than the event has. */
public interface TicketSales {

    /** True if the buyer got a seat. */
    boolean buy(String eventId, String buyerId);
}
