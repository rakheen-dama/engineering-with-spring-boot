package com.engineeringwithspringboot.multistep.order;

import java.util.Map;
import org.springframework.stereotype.Service;

/** Saves an order, then hands it to the chosen strategy. Also routes warehouse picks. */
@Service
public class OrderService {

    private final Map<String, FulfillmentStrategy> strategies;
    private final OrderStore store;

    public OrderService(Map<String, FulfillmentStrategy> strategies, OrderStore store) {
        this.strategies = strategies;
        this.store = store;
    }

    public long place(String strategy, OrderRequest request) {
        long id = create(strategy, request);
        start(id);
        return id;
    }

    /** Saves the order without starting it (tests arm failures in between). */
    public long create(String strategy, OrderRequest request) {
        if (request.pickRequired() && !strategy(strategy).waitsForPick()) {
            throw new IllegalArgumentException(strategy + " has no pick step; use saga, in-memory-wait or temporal");
        }
        return store.create(strategy, request);
    }

    public void start(long orderId) {
        strategy(store.get(orderId).strategy()).start(orderId);
    }

    /** The warehouse scanner calls this. It may land on any instance of the app. */
    public void picked(long orderId) {
        strategy(store.get(orderId).strategy()).picked(orderId);
    }

    public Order get(long orderId) {
        return store.get(orderId);
    }

    private FulfillmentStrategy strategy(String key) {
        var strategy = strategies.get(key);
        if (strategy == null) {
            throw new UnknownStrategyException(key);
        }
        return strategy;
    }
}
