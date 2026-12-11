package com.engineeringwithspringboot.cassandra.tickets;

public record Ticket(int sectionId, int seatId, int price) {
}
