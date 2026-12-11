package com.engineeringwithspringboot.cassandra.tickets;

class SectionSummariesTest extends TicketBrowsingContractTest {

    @Override
    protected String strategy() {
        return "section-summary";
    }
}
