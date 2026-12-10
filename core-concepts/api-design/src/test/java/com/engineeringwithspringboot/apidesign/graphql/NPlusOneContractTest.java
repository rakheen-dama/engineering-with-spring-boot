package com.engineeringwithspringboot.apidesign.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.apidesign.ApiDesignTest;
import com.engineeringwithspringboot.apidesign.support.Api;
import com.engineeringwithspringboot.apidesign.support.Statements;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 3: a GraphQL list of 100 events with their venues costs at most two SQL statements (one for the events,
 * one for all their venues), as counted by {@code pg_stat_statements}, however long the list is.
 */
@ApiDesignTest
public abstract class NPlusOneContractTest {

    static final int EVENTS = 100;
    static final long MAX_STATEMENTS = 2;

    @Autowired Api api;
    @Autowired Statements statements;

    @Autowired org.springframework.jdbc.core.simple.JdbcClient jdbc;

    protected abstract String strategy();

    /** The 100 newest events, each at its own venue (a DataLoader would fold repeated venue ids into one). */
    @org.junit.jupiter.api.BeforeEach
    void aHundredNewEventsAtAHundredVenues() {
        jdbc.sql("""
                WITH v AS (
                    INSERT INTO venues (name, city, address)
                    SELECT 'Graph venue ' || n, 'Durban', n || ' Beach Road' FROM generate_series(1, ?) AS n
                    RETURNING id)
                INSERT INTO events (venue_id, name, starts_at) SELECT id, 'Graph event', now() FROM v
                """).param(EVENTS).update();
    }

    @Test
    void aHundredEventsWithTheirVenuesTakeTwoStatements() {
        var query = Api.JSON.writeValueAsString(Map.of("query",
                "{ events(first: %d) { name venue { name city } } }".formatted(EVENTS)));
        statements.reset();

        var response = api.post("/graphql?strategy=" + strategy(), query);

        long ran = statements.reading("events", "venues");
        var events = response.json().get("data").get("events");
        assertThat(events.size()).as(response.text()).isEqualTo(EVENTS);
        for (var event : events) assertThat(event.get("venue").get("name").asString()).startsWith("Graph venue");
        assertThat(ran).as("SQL statements reading events or venues").isLessThanOrEqualTo(MAX_STATEMENTS);
    }
}
