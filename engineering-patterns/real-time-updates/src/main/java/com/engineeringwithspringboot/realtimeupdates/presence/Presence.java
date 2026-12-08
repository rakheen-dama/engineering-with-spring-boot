package com.engineeringwithspringboot.realtimeupdates.presence;

import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.springframework.stereotype.Component;

/**
 * Episode 7: who is connected to a room, as this instance sees it. It stands in for any
 * per-room state that is expensive to share between servers (a document being edited, a game's
 * state). It is only the whole truth on an instance that holds every connection to the room.
 */
@Component
public class Presence {

    private final ConcurrentMap<Long, ConcurrentMap<String, Integer>> byRoom = new ConcurrentHashMap<>();

    public void join(long roomId, String user) {
        if (user.isBlank()) return;
        byRoom.computeIfAbsent(roomId, _ -> new ConcurrentHashMap<>()).merge(user, 1, Integer::sum);
    }

    public void leave(long roomId, String user) {
        if (user.isBlank()) return;
        byRoom.computeIfPresent(roomId, (_, users) -> {
            users.computeIfPresent(user, (_, n) -> n == 1 ? null : n - 1);
            return users.isEmpty() ? null : users;
        });
    }

    public Set<String> users(long roomId) {
        return new TreeSet<>(byRoom.getOrDefault(roomId, new ConcurrentHashMap<>()).keySet());
    }
}
