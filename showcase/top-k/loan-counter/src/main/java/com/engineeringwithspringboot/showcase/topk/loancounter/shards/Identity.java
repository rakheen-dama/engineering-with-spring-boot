package com.engineeringwithspringboot.showcase.topk.loancounter.shards;

import java.util.ArrayList;

/**
 * What a shard was made for. With another number of shards or partitions, titles would be counted on other shards than before; in
 * another zone, days would begin at other times than those in the tables.
 */
record Identity(int shards, int partitions, String timeZone) {

    private record Stored(int shard, int shards, int partitions, String timeZone) {
    }

    /** Written at the first start. @throws CannotCount if it was made for something else */
    void check(Shard shard) {
        var stored = shard.write(minute -> {
            shard.db().sql("""
                    INSERT INTO shard_identity (id, shard, shards, partitions, time_zone) VALUES (1, ?, ?, ?, ?)
                    ON CONFLICT (id) DO NOTHING""").params(shard.index(), shards, partitions, timeZone).update();
            return shard.db().sql("SELECT shard, shards, partitions, time_zone FROM shard_identity").query(Stored.class).single();
        });
        var wrong = new ArrayList<String>();
        if (stored.shard() != shard.index()) {
            wrong.add("is shard " + stored.shard() + ", not " + shard.index() + " (COUNTER_DB_URLS: the order)");
        }
        if (stored.shards() != shards) {
            wrong.add("is one of " + stored.shards() + " shards, not of " + shards + " (COUNTER_DB_URLS)");
        }
        if (stored.partitions() != partitions) {
            wrong.add("was made for " + stored.partitions() + " partitions, not " + partitions);
        }
        if (!stored.timeZone().equals(timeZone)) {
            wrong.add("has days of " + stored.timeZone() + ", not of " + timeZone + " (NETWORK_TIME_ZONE)");
        }
        if (!wrong.isEmpty()) {
            throw new CannotCount("the database at place " + shard.index() + " " + String.join(", ", wrong));
        }
    }
}
