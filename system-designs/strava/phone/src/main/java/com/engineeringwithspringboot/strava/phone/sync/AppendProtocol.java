package com.engineeringwithspringboot.strava.phone.sync;

import com.engineeringwithspringboot.strava.phone.recording.GpsPoint;
import com.engineeringwithspringboot.strava.phone.recording.Recording;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;
import org.springframework.http.HttpMethod;

/**
 * Episode 5's ❌ option, the source's API: create an activity, add points to it, set its state. "Create" and "add" mean
 * something new each time they are sent, so when a reply is lost there is no right thing to do: sending again may do it
 * twice, not sending again may not do it at all.
 */
public class AppendProtocol implements Protocol {

    record Start(String type, java.time.Instant at) {
    }

    private final Network network;

    public AppendProtocol(Network network) {
        this.network = network;
    }

    @Override
    public void start(Recording recording) {
        if (recording.serverId() == null) {
            var reply = network.send(recording.athleteId(), HttpMethod.POST, activities(recording),
                    new Start(recording.type(), recording.states().getFirst().at()));
            recording.serverId(UUID.fromString(reply.body().get("activityId").asString()));
        }
    }

    @Override
    public void points(Recording recording, int first, List<GpsPoint> points) {
        if (recording.serverId() == null) {
            throw new SyncException("the server hasn't created the activity", null);
        }
        network.send(recording.athleteId(), HttpMethod.POST, activity(recording) + "/points", points);
    }

    @Override
    public OptionalInt complete(Recording recording) {
        for (var change : recording.states().subList(1, recording.states().size())) {
            network.send(recording.athleteId(), HttpMethod.PATCH, activity(recording),
                    Map.of("state", change.state(), "at", change.at()));
        }
        return OptionalInt.empty();
    }

    private static String activities(Recording recording) {
        return "/v1/athletes/" + recording.athleteId() + "/activities";
    }

    private static String activity(Recording recording) {
        return activities(recording) + "/" + recording.serverId();
    }
}
