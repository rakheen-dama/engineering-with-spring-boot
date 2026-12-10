package com.engineeringwithspringboot.apidesign.access;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.apidesign.ApiDesignTest;
import com.engineeringwithspringboot.apidesign.support.Api;
import com.engineeringwithspringboot.apidesign.support.Tokens;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 8: authenticated is not authorized. Customers see and cancel only their own bookings, venue managers
 * work only on their own venue, a reporting partner's API key reads reports and nothing else, admins may do
 * anything. Checked over REST and GraphQL: requests that should be refused and were allowed (bound: 0), requests
 * that should be allowed and were refused (bound: 0), and rows changed in someone else's booking (bound: 0).
 */
@ApiDesignTest
public abstract class AccessContractTest {

    static final String PARTNER_KEY = "partner-test-key-1";

    @Autowired Api api;
    @Autowired Tokens tokens;
    @Autowired JdbcClient jdbc;

    protected abstract String policy();

    record Check(String who, String method, String path, String body, boolean allowed) {
    }

    String[] credentials(String who) {
        return who.equals("partner") ? new String[] {"X-Api-Key", PARTNER_KEY} : tokens.bearer(who);
    }

    long book(String who, long event) {
        var reply = api.post("/events/%d/bookings".formatted(event), "{\"section\":\"Balcony\",\"quantity\":1}",
                "Authorization", "Bearer " + tokens.of(who), "Idempotency-Key", UUID.randomUUID().toString());
        assertThat(reply.status()).as(reply.text()).isEqualTo(201);
        return reply.json().get("id").asLong();
    }

    static String graphqlBooking(long id) {
        return Api.JSON.writeValueAsString(Map.of("query", "{ booking(id: %d) { id user } }".formatted(id)));
    }

    boolean succeeded(Check check, Api.Response reply) {
        if (check.path().startsWith("/graphql")) {
            var booking = reply.json().path("data").path("booking");
            return reply.status() == 200 && !booking.isMissingNode() && !booking.isNull();
        }
        return reply.status() / 100 == 2;
    }

    @Test
    void everyoneMayDoWhatTheirRoleAllowsToWhatTheyOwnAndNothingElse() {
        long alices = book("alice", 1);   // venue 1 (manager-a)
        long bobs = book("bob", 2);       // venue 2 (manager-b)
        var newEvent = "{\"name\":\"Late show\",\"startsAt\":\"2027-09-01T20:00:00+02:00\"}";
        var checks = List.of(
                new Check("alice", "GET", "/bookings/" + alices, null, true),
                new Check("alice", "GET", "/bookings/" + bobs, null, false),
                new Check("alice", "GET", "/bookings?user=bob", null, false),
                new Check("alice", "GET", "/bookings?user=alice", null, true),
                new Check("admin", "GET", "/bookings?user=bob", null, true),
                new Check("admin", "GET", "/bookings/" + bobs, null, true),
                new Check("manager-a", "GET", "/bookings/" + bobs, null, false),
                new Check("manager-a", "POST", "/venues/1/events", newEvent, true),
                new Check("manager-a", "POST", "/venues/2/events", newEvent, false),
                new Check("alice", "POST", "/venues/1/events", newEvent, false),
                new Check("manager-a", "GET", "/venues/1/sales", null, true),
                new Check("manager-a", "GET", "/venues/2/sales", null, false),
                new Check("alice", "GET", "/venues/1/sales", null, false),
                new Check("partner", "GET", "/reports/sales", null, true),
                new Check("alice", "GET", "/reports/sales", null, false),
                new Check("manager-a", "POST", "/events/1/bookings", "{\"section\":\"GA\",\"quantity\":1}", false),
                new Check("partner", "POST", "/events/1/bookings", "{\"section\":\"GA\",\"quantity\":1}", false),
                new Check("alice", "POST", "/graphql", graphqlBooking(alices), true),
                new Check("alice", "POST", "/graphql", graphqlBooking(bobs), false),
                new Check("alice", "DELETE", "/bookings/" + bobs, null, false),
                new Check("alice", "DELETE", "/bookings/" + alices, null, true));

        var wronglyAllowed = new ArrayList<String>();
        var wronglyRefused = new ArrayList<String>();
        for (var check : checks) {
            var path = check.path() + (check.path().contains("?") ? "&" : "?") + "access=" + policy();
            var headers = new ArrayList<>(List.of(credentials(check.who())));
            headers.addAll(List.of("Idempotency-Key", UUID.randomUUID().toString()));
            var reply = api.send(check.method(), path, check.body(), java.time.Duration.ofSeconds(10),
                    headers.toArray(String[]::new));
            var line = "%s %s %s -> %d".formatted(check.who(), check.method(), check.path(), reply.status());
            if (succeeded(check, reply) && !check.allowed()) wronglyAllowed.add(line);
            if (!succeeded(check, reply) && check.allowed()) wronglyRefused.add(line + " " + reply.text());
        }
        var bobsStatus = jdbc.sql("SELECT status FROM bookings WHERE id = ?").param(bobs).query(String.class).single();
        var alicesStatus = jdbc.sql("SELECT status FROM bookings WHERE id = ?").param(alices).query(String.class).single();

        assertThat(wronglyAllowed).as("%d of %d requests that should be refused were allowed", wronglyAllowed.size(),
                checks.stream().filter(c -> !c.allowed()).count()).isEmpty();
        assertThat(wronglyRefused).as("requests that should be allowed were refused").isEmpty();
        assertThat(bobsStatus).as("bob's booking after alice tried to cancel it").isEqualTo("CONFIRMED");
        assertThat(alicesStatus).as("alice's booking after she cancelled it").isEqualTo("CANCELLED");
    }
}
