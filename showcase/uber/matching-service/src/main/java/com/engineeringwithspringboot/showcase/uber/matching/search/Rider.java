package com.engineeringwithspringboot.showcase.uber.matching.search;

import java.util.List;

/**
 * Somebody who waits in a batch.
 *
 * @param round      goes back with the answer
 * @param passedOver drivers who have been asked for this ride, or were busy a moment ago
 */
public record Rider(RideRequest ride, String round, int radiusMetres, List<String> passedOver) {
}
