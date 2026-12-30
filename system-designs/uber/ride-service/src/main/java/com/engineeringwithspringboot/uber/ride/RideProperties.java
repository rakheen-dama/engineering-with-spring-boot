package com.engineeringwithspringboot.uber.ride;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Every option is one property (compose.yaml passes each through).
 *
 * @param rest        how long a driver who didn't answer gets no offers (episode 7b); longer than {@code matchWithin}, so
 *                    that no rider meets the same silent driver after somebody else has
 * @param matchWithin how long a ride may look for a driver
 * @param matchingUrl matching-service, called by episode 6's ❌ only
 */
@ConfigurationProperties("rides")
public record RideProperties(Request request, Assign assign, Handoff handoff, NoAnswer noAnswer,
                             Duration rest, Duration matchWithin, Duration fareValid,
                             Duration relayInterval, Topics topics, URI mapsUrl, URI matchingUrl) {

    /** Episode 2: what a repeated request does. */
    public enum Request { INSERT, FARE_ONCE }

    /** Episode 5b: what is checked when a driver says yes. */
    public enum Assign { TRUST_LOCK, CONDITIONAL }

    /** Episode 6: how matching-service hears of a new ride. */
    public enum Handoff { DIRECT, OUTBOX }

    /** Episode 7b: what happens to a driver who let an offer run out. */
    public enum NoAnswer { ASK_AGAIN, REST }

    public record Topics(String requests, String updates, String drivers, int partitions) {
    }
}
