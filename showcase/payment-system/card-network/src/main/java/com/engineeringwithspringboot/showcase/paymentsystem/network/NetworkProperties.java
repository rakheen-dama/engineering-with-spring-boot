package com.engineeringwithspringboot.showcase.paymentsystem.network;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** @param lostAnswerHold how long a "lost" answer or request keeps its caller waiting: longer than any of them waits */
@ConfigurationProperties("network")
public record NetworkProperties(Duration lostAnswerHold) {
}
