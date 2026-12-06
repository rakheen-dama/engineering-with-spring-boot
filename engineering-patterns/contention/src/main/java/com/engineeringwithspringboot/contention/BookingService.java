package com.engineeringwithspringboot.contention;

import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/** Looks up a {@link BookingStrategy} by bean name and delegates to it. */
@Service
public class BookingService {

    private final Map<String, BookingStrategy> strategies;

    public BookingService(Map<String, BookingStrategy> strategies) {
        this.strategies = Map.copyOf(strategies);
    }

    public BookingResult book(String strategy, long eventId, String userId) {
        return UnknownStrategyException.lookup(strategies, strategy).book(eventId, userId);
    }

    public Set<String> availableStrategies() {
        return strategies.keySet();
    }
}
