package com.engineeringwithspringboot.cassandra.tickets;

/** One section on the venue map: how many seats are left, and the cheapest. */
public record SectionSummary(int sectionId, int available, int priceFloor) {
}
