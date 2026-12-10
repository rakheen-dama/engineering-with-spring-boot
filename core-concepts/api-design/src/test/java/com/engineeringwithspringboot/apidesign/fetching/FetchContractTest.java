package com.engineeringwithspringboot.apidesign.fetching;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.apidesign.ApiDesignTest;
import com.engineeringwithspringboot.apidesign.catalog.Catalog;
import com.engineeringwithspringboot.apidesign.support.Api;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 2: the phone's event card (name, date, venue name, lowest price) for an event with 2,000 seats loads in
 * one request and at most {@value #MAX_BYTES} response bytes.
 */
@ApiDesignTest
public abstract class FetchContractTest {

    static final long EVENT = 1;
    static final int MAX_BYTES = 1_024;

    @Autowired Map<String, CardFetch> fetchers;
    @Autowired Api api;
    @Autowired Catalog catalog;

    protected abstract String strategy();

    @Test
    void theCardShowsTheRightFourFields() {
        var event = catalog.event(EVENT);

        var card = fetchers.get(strategy()).load(api.uri(""), EVENT, new Wire());

        assertThat(card).isEqualTo(new EventCard(event.name(), event.startsAt().toInstant(),
                catalog.venue(event.venueId()).name(), catalog.lowestPrice(EVENT).orElseThrow()));
    }

    @Test
    void oneRequestAndAtMostAKilobyte() {
        var wire = new Wire();

        fetchers.get(strategy()).load(api.uri(""), EVENT, wire);

        var measured = "%d requests, %,d response bytes".formatted(wire.requests(), wire.bytes());
        assertThat(wire.requests()).as("requests for one card (%s)", measured).isEqualTo(1);
        assertThat(wire.bytes()).as("response bytes for one card (%s)", measured).isLessThanOrEqualTo(MAX_BYTES);
    }
}
