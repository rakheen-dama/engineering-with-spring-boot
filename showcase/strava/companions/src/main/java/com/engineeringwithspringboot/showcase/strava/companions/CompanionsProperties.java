package com.engineeringwithspringboot.showcase.strava.companions;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param fellmarkUrl    the public API, at the gateway
 * @param journalDir     the phones' storage
 * @param journalEvery   points wait in memory this long, then are written with the next one
 * @param chunkPoints    points in one request
 * @param saveTimeout    how long a request that saves is waited for
 * @param saveAttempts   how often it is sent before the phone waits for {@code saveAgainEvery}
 * @param saveBackoff    the first pause between two tries; the next is twice as long
 * @param liveTimeout    how long a live update is waited for
 * @param liveEvery      an update goes out after this time also when nothing has happened
 * @param historyDays    how many days before today the people have been active
 */
@ConfigurationProperties("companions")
public record CompanionsProperties(URI fellmarkUrl, Path journalDir, Duration journalEvery, int chunkPoints, Duration saveTimeout,
                                   int saveAttempts, Duration saveBackoff, Duration saveAgainEvery, Duration liveTimeout,
                                   Duration liveEvery, int historyDays) {
}
