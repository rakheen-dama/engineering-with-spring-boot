package com.engineeringwithspringboot.apidesign.versioning;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.apidesign.ApiDesignTest;
import com.engineeringwithspringboot.apidesign.support.Api;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Episode 7: v2 changes what {@code price} means. A client written against v1 (it sends {@code API-Version: 1},
 * or nothing) keeps reading the right price; a v2 client gets the new shape; v1 replies say when v1 goes away.
 */
@ApiDesignTest
public abstract class VersioningContractTest {

    /** Ticket 1 is a VIP seat at 120.00. */
    static final long TICKET = 1;

    /** The mobile app as shipped two years ago: its own copy of v1, minus a field it never needed. */
    record OldAppTicket(long id, String section, String seat, BigDecimal price) {
    }

    /** Old app versions read leniently (a tolerant reader), so an added field never breaks them. */
    static final JsonMapper OLD_APP = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    @Autowired Api api;

    protected abstract String strategy();

    @Test
    void anOldClientStillReadsThePrice() {
        for (var headers : new String[][] {{}, {"API-Version", "1"}}) {
            var reply = api.get("/tickets/%d?strategy=%s".formatted(TICKET, strategy()), headers);

            OldAppTicket ticket = null;
            String error = null;
            try {
                ticket = OLD_APP.readValue(reply.body(), OldAppTicket.class);
            } catch (RuntimeException e) {
                error = e.getMessage().lines().findFirst().orElse("");
            }
            assertThat(error).as("old client reading %s (headers %s)", reply.text(), String.join(" ", headers)).isNull();
            assertThat(ticket.price()).isEqualByComparingTo("120.00");
        }
    }

    @Test
    void aNewClientGetsTheNewShape() {
        var reply = api.get("/tickets/%d?strategy=%s".formatted(TICKET, strategy()), "API-Version", "2");

        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        assertThat(reply.json().get("price").get("amount").asString()).isEqualTo("120.00");
        assertThat(reply.json().get("price").get("currency").asString()).isEqualTo("ZAR");
    }

    @Test
    void versionOneRepliesAnnounceTheirEnd() {
        var v1 = api.get("/tickets/%d?strategy=%s".formatted(TICKET, strategy()), "API-Version", "1");
        var v2 = api.get("/tickets/%d?strategy=%s".formatted(TICKET, strategy()), "API-Version", "2");

        assertThat(v1.json().get("price").isNumber()).as("a v1 reply in the v1 shape: %s", v1.text()).isTrue();
        assertThat(v1.header("Deprecation")).as("v1 Deprecation header").isNotNull();
        assertThat(v1.header("Sunset")).as("v1 Sunset header").contains("2027");
        assertThat(v2.header("Deprecation")).as("v2 Deprecation header").isNull();
        assertThat(api.get("/events?limit=1").header("Deprecation")).as("an endpoint that has only one version").isNull();
    }
}
