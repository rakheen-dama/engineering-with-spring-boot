package com.engineeringwithspringboot.uber.matching.step;

/** A driver and how far they are from the rider. */
public record Candidate(String driverId, double metres) {
}
