package com.engineeringwithspringboot.apidesign.session;

import com.engineeringwithspringboot.apidesign.security.Caller;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * ❌ Sessions in this instance's memory: the server remembers you, so only this server does. Behind a load
 * balancer, the next request lands on another instance and you are a stranger (or you need sticky sessions,
 * and a restart or a scale-down logs everyone out).
 */
@Component("memory")
class MemorySessions implements SessionStore {

    record Session(Caller caller, Instant expires) {
    }

    private final Map<String, Session> sessions = new ConcurrentHashMap<>();

    @Override
    public String create(Caller caller, Duration ttl) {
        var id = UUID.randomUUID().toString();
        sessions.put(id, new Session(caller, Instant.now().plus(ttl)));
        return id;
    }

    @Override
    public Optional<Caller> find(String id) {
        return Optional.ofNullable(sessions.get(id)).filter(s -> s.expires().isAfter(Instant.now())).map(Session::caller);
    }

    @Override
    public void revoke(String id) {
        sessions.remove(id);
    }
}
