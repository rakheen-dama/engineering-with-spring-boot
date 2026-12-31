package com.engineeringwithspringboot.showcase.uber.location.drivers;

import java.util.List;

/**
 * What a search found.
 *
 * @param asked   the regions its circle touches, the one it is centred in first
 * @param drivers the nearest first
 */
record Search(List<Asked> asked, List<Seen> drivers) {

    /** @param shard counted from 0 */
    record Asked(String region, int shard) {
    }

    long shards() {
        return asked.stream().map(Asked::shard).distinct().count();
    }
}
