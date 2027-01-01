package com.engineeringwithspringboot.showcase.topk.loancounter.shards;

/**
 * Something each shard needs before its first loan is counted. Every bean of this type is called once per shard and start, after
 * the migrations and the check of its identity and before anybody gets the shard from {@link Shards}; again every second for as
 * long as it throws, except for {@link CannotCount}, which ends the start.
 */
public interface ShardPreparation {

    void prepare(Shard shard);
}
