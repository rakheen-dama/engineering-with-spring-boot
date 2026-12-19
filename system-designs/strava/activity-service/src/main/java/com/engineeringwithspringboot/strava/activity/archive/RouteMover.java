package com.engineeringwithspringboot.strava.activity.archive;

import com.engineeringwithspringboot.strava.activity.shard.Shard;
import java.time.LocalDate;
import java.util.UUID;

/** Episode 7b: moves one month's routes of one shard from Postgres to object storage, and drops the partition. */
public interface RouteMover {

    record Route(String athleteId, UUID activityId, byte[] data) {
    }

    void move(Shard shard, LocalDate month);
}
