package com.engineeringwithspringboot.showcase.uber.matching.search;

import java.time.Duration;

/**
 * The settings of a search (contracts/matching.md). A search keeps those it was started with.
 *
 * @param batchWindow     how long the first rider of a batch waits for others
 * @param pause           after a round in which nobody could be asked
 * @param radiusMetres    how far to look at first; doubled when nobody is there, up to {@code maxRadiusMetres}
 * @param candidates      how many new drivers a search looks for
 * @param leastOffer      nobody is asked with less time than this
 */
public record Rules(Duration batchWindow, Duration pause, int radiusMetres, int maxRadiusMetres, int candidates, Duration leastOffer) {
}
