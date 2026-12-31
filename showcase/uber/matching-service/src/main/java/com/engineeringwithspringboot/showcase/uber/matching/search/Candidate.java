package com.engineeringwithspringboot.showcase.uber.matching.search;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** A free driver, and how far they are from the rider. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Candidate(String driverId, double metres) {
}
