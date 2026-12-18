package com.engineeringwithspringboot.showcase.contention.app;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param holdTtl        how long a buyer has to pay
 * @param poolCap        the most rows a standing tier's pool holds, whatever its stock
 * @param bestAvailableTurns how many best-available requests may be at the database at once, per instance
 * @param bestAvailableWait  how long one waits for its turn before it is told "busy"
 * @param sweepInterval  how often lapsed holds are marked {@code expired}
 * @param retention      how long released and expired orders are kept
 * @param environment    shown in the UI's top bar: {@code local} or {@code k3d}
 * @param jaegerUrl      the trace viewer the UI links trace ids to
 * @param lessonUrl      the lesson module this app is the final version of
 * @param crowdUrl       the demo crowd; blank in production: the demo route then doesn't exist
 * @param crowdHealthUrl the demo crowd's actuator
 */
@ConfigurationProperties("frontrow")
public record FrontrowProperties(Duration holdTtl, int poolCap, int bestAvailableTurns,
                                 Duration bestAvailableWait, Duration sweepInterval, Duration retention,
                                 String environment, String jaegerUrl, String lessonUrl, String crowdUrl,
                                 URI crowdHealthUrl) {

    public boolean demoCrowd() {
        return crowdUrl != null && !crowdUrl.isBlank();
    }
}
