package com.engineeringwithspringboot.apidesign.session;

import com.engineeringwithspringboot.apidesign.security.Caller;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Sessions in Postgres, shared by every instance: any instance serves any request. The price is one lookup per
 * request; the gain is that logging out (or an admin revoking a session) takes effect on the next request.
 */
@Component("jdbc")
class JdbcSessions implements SessionStore {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;

    JdbcSessions(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String create(Caller caller, Duration ttl) {
        var bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        var id = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.sql("INSERT INTO api_sessions (id, user_name, roles, expires_at) VALUES (?, ?, ?, ?)")
                .params(id, caller.name(), String.join(",", caller.roles()), OffsetDateTime.now().plus(ttl)).update();
        return id;
    }

    @Override
    public Optional<Caller> find(String id) {
        return jdbc.sql("SELECT user_name, roles FROM api_sessions WHERE id = ? AND expires_at > now()").param(id)
                .query((rs, n) -> new Caller(rs.getString("user_name"), Set.of(rs.getString("roles").split(","))))
                .optional();
    }

    @Override
    public void revoke(String id) {
        jdbc.sql("DELETE FROM api_sessions WHERE id = ?").param(id).update();
    }
}
