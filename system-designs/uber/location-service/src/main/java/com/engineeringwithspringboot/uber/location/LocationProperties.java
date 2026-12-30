package com.engineeringwithspringboot.uber.location;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Every option is one property (compose.yaml passes each through).
 *
 * @param forgetAfter      a driver who hasn't pinged for this long isn't found any more (episode 3b)
 * @param regionResolution the H3 resolution of a region: one Redis key, on one shard (episode 10)
 */
@ConfigurationProperties("location")
public record LocationProperties(Store store, Expiry expiry, Duration forgetAfter, Availability availability,
                                 Sharding sharding, int regionResolution, Duration batchInterval, String group,
                                 Topics topics, Redis redis, Database database) {

    /** Episode 3: where positions are kept. */
    public enum Store { TABLE, GIST_BATCHED, REDIS_GEO }

    /** Episode 3b: what happens to a phone that has gone silent. */
    public enum Expiry { NONE, LAST_SEEN }

    /** Episode 8: whether drivers on a ride are left out. */
    public enum Availability { IGNORE, EVENTS }

    /** Episode 10: which shard a position is on, and which ones a search asks. */
    public enum Sharding { BY_DRIVER, HOME_CELL, CELL_AND_NEIGHBOURS }

    public record Topics(String drivers, int partitions) {
    }

    public record Redis(List<String> nodes, String username, String password, String prefix, Duration timeout) {
    }

    public record Database(String url, String username, String password) {
    }
}
