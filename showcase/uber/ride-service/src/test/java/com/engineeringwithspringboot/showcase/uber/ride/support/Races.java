package com.engineeringwithspringboot.showcase.uber.ride.support;

import static org.awaitility.Awaitility.await;

import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.function.Supplier;

/** Steps of one ride that meet: each waits for the ride's row, in this order, until somebody else lets go of it. */
public final class Races {

    private Races() {
    }

    @SafeVarargs
    public static <T> List<T> inLine(UUID ride, Supplier<T>... steps) {
        return inLine("rides", "SELECT 1 FROM rides WHERE id = '" + ride + "' FOR UPDATE", steps);
    }

    @SafeVarargs
    public static <T> List<T> inLine(String database, String lock, Supplier<T>... steps) {
        try (var holder = Postgres.connect(database); var statement = holder.createStatement()) {
            holder.setAutoCommit(false);
            statement.execute(lock);
            var running = new ArrayList<Future<T>>();
            try {
                for (var step : steps) {
                    running.addAll(Together.start(1, i -> step.get()));
                    await("the next one waits").atMost(Duration.ofSeconds(2)).pollInterval(Duration.ofMillis(5)).pollDelay(Duration.ZERO)
                            .until(() -> Postgres.waiting(database) >= running.size());
                }
            } finally {
                holder.commit();
            }
            return Together.results(running);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
