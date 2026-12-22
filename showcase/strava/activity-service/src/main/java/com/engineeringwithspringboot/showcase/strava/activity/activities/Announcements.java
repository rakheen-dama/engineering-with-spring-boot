package com.engineeringwithspringboot.showcase.strava.activity.activities;

import com.engineeringwithspringboot.showcase.strava.activity.ActivityProperties;
import com.engineeringwithspringboot.showcase.strava.activity.events.Outbox;
import com.engineeringwithspringboot.showcase.strava.activity.shards.Shard;
import org.springframework.stereotype.Component;

/** Tells the others how an activity stands, in the transaction that changed it; one athlete's events in their order. */
@Component
class Announcements {

    private final Outbox outbox;
    private final String topic;

    Announcements(Outbox outbox, ActivityProperties properties) {
        this.outbox = outbox;
        this.topic = properties.topics().activities();
    }

    void changed(Shard shard, Activity activity) {
        outbox.add(shard, topic, activity.athleteId(), ActivityEvent.of(activity));
    }
}
