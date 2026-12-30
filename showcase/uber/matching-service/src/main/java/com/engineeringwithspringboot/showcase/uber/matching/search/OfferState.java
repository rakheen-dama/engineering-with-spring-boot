package com.engineeringwithspringboot.showcase.uber.matching.search;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;

/**
 * How ride-service says an offer stands.
 *
 * @param outcome null while nobody has answered
 * @param over    its end has come, by ride-service's clock
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record OfferState(Outcome outcome, boolean over, Instant expiresAt) {

    public enum Outcome { ACCEPTED, DECLINED, WITHDRAWN }
}
