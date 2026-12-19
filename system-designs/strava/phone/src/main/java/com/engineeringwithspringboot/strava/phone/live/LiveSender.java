package com.engineeringwithspringboot.strava.phone.live;

import com.engineeringwithspringboot.strava.phone.recording.GpsPoint;
import com.engineeringwithspringboot.strava.phone.recording.Recording;
import com.engineeringwithspringboot.strava.phone.sync.Network;
import com.engineeringwithspringboot.strava.phone.sync.SyncException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Tells friends where the athlete is, point by point, if the athlete shares. Best effort: an update that fails is
 * dropped and the next one goes out as usual. The recording doesn't depend on any of it (episode 9).
 */
@Component
public class LiveSender {

    record LivePoint(int seq, double lat, double lon, Instant at) {
    }

    record Update(UUID activityId, String type, String state, int distanceMeters, int movingSeconds,
                  List<LivePoint> points) {
    }

    private final Network network;
    private final LiveChannel channel;

    LiveSender(Network network, LiveChannel channel) {
        this.network = network;
        this.channel = channel;
    }

    public void point(Recording recording) {
        if (recording.shared()) {
            int seq = recording.points().size() - 1;
            GpsPoint p = recording.points().getLast();
            send(recording, p.at(), List.of(new LivePoint(seq, p.lat(), p.lon(), p.at())));
        }
    }

    public void stateChanged(Recording recording) {
        if (recording.shared()) {
            send(recording, recording.states().getLast().at(), List.of());
        }
    }

    private void send(Recording recording, Instant now, List<LivePoint> points) {
        var state = switch (recording.state()) {
            case STARTED -> "RECORDING";
            case PAUSED -> "PAUSED";
            case COMPLETE -> "FINISHED";
        };
        var update = new Update(recording.id(), recording.type(), state, recording.distanceMeters(),
                recording.movingSeconds(now), points);
        channel.run(() -> {
            try {
                network.sendLive(recording.athleteId(), "/v1/athletes/" + recording.athleteId() + "/live", update);
            } catch (SyncException e) {
                // dropped: friends see a gap
            }
        });
    }
}
