package com.engineeringwithspringboot.temporal.dispatch;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The drivers' phones, for tests: watches the offers in one city and answers each one with what
 * the script says (accept, decline, or nothing at all, so the offer times out).
 */
final class Drivers implements AutoCloseable {

    private final Thread thread;
    private volatile boolean running = true;

    Drivers(JdbcClient jdbc, DispatchStrategy strategy, String city, BiFunction<String, String, Optional<Boolean>> script) {
        Set<String> seen = new HashSet<>();
        thread = Thread.ofVirtual().start(() -> {
            while (running) {
                for (var offer : jdbc.sql("SELECT ride_id, driver_id FROM offers WHERE city = ?").param(city)
                        .query((rs, n) -> new String[]{rs.getString(1), rs.getString(2)}).list()) {
                    if (!seen.add(offer[0] + "/" + offer[1])) continue;
                    script.apply(offer[0], offer[1]).ifPresent(accept ->
                            strategy.respond(city, new DriverAnswer(offer[0], offer[1], accept)));
                }
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
    }

    @Override
    public void close() {
        running = false;
        try {
            thread.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
