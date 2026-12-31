package com.engineeringwithspringboot.showcase.uber.matching.search;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

/**
 * location-service's answer.
 *
 * @param region where the rider is: the riders of one region are matched together
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Found(String region, int shard, int regionsAsked, List<Candidate> drivers) {

    /** How this driver was found. A batch may choose somebody who isn't among them: then nobody here knows how far they are. */
    FoundBy by(String driverId) {
        var metres = drivers.stream().filter(d -> d.driverId().equals(driverId)).findFirst().map(d -> (int) Math.round(d.metres()));
        return new FoundBy(region, shard, regionsAsked, metres.orElse(null));
    }
}
