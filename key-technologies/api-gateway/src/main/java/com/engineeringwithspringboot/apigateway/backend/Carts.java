package com.engineeringwithspringboot.apigateway.backend;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * Each caller's own cart, keyed by the {@code X-Api-Key} the caller sends. {@code GET /cart} reads it,
 * {@code POST /cart/items} adds the request body as an item. Like many real services, it sends no
 * Cache-Control header at all.
 */
final class Carts implements Function<Received, Reply> {

    private final Map<String, List<String>> carts = new ConcurrentHashMap<>();

    void clear() {
        carts.clear();
    }

    @Override
    public Reply apply(Received request) {
        var owner = request.header("X-Api-Key").stream().findFirst().orElse("anonymous");
        var cart = carts.computeIfAbsent(owner, k -> new CopyOnWriteArrayList<>());
        if (request.method().equals("POST")) {
            cart.add(request.body());
            return Reply.json(201, Json.write(Map.of("owner", owner, "items", cart)));
        }
        return Reply.json(200, Json.write(Map.of("owner", owner, "items", cart)));
    }
}
