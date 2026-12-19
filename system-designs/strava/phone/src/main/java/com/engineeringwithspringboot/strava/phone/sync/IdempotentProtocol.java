package com.engineeringwithspringboot.strava.phone.sync;

import com.engineeringwithspringboot.strava.phone.recording.GpsPoint;
import com.engineeringwithspringboot.strava.phone.recording.Recording;
import com.engineeringwithspringboot.strava.phone.recording.StateChange;
import java.util.List;
import java.util.OptionalInt;
import org.springframework.http.HttpMethod;

/**
 * Episode 5's fix: the phone names everything. These points belong at position 2,000 of activity 0198...; activity
 * 0198... has these states and this many points. Every request can be sent twice and means the same thing, so the
 * answer to a lost reply is always: send it again.
 */
public class IdempotentProtocol implements Protocol {

    record Complete(String type, List<StateChange> states, int points) {
    }

    private final Network network;

    public IdempotentProtocol(Network network) {
        this.network = network;
    }

    @Override
    public void start(Recording recording) {
    }

    @Override
    public void points(Recording recording, int first, List<GpsPoint> points) {
        network.send(recording.athleteId(), HttpMethod.PUT, activity(recording) + "/points/" + first, points);
    }

    @Override
    public OptionalInt complete(Recording recording) {
        var reply = network.send(recording.athleteId(), HttpMethod.PUT, activity(recording),
                new Complete(recording.type(), recording.states(), recording.points().size()));
        return reply.status() == 409 ? OptionalInt.of(reply.body().get("missingFrom").asInt()) : OptionalInt.empty();
    }

    private static String activity(Recording recording) {
        return "/v1/athletes/" + recording.athleteId() + "/activities/" + recording.id();
    }
}
