package com.engineeringwithspringboot.strava.phone.recording;

import com.engineeringwithspringboot.strava.phone.sync.AppendProtocol;
import com.engineeringwithspringboot.strava.phone.sync.SyncException;
import java.util.List;

/**
 * Episode 4's first ❌ option, the source's first design: the server does the recording, one request per point. Where
 * there is no network there is no recording.
 */
public class OnlineRecorder implements Recorder {

    private final AppendProtocol server;

    public OnlineRecorder(AppendProtocol server) {
        this.server = server;
    }

    @Override
    public void started(Recording recording) {
        try {
            server.start(recording);
        } catch (SyncException e) {
            // no network at the start: the activity is created when it's saved
        }
    }

    @Override
    public void point(Recording recording) {
        try {
            server.points(recording, recording.points().size() - 1, List.of(recording.points().getLast()));
        } catch (SyncException e) {
            // this point is gone
        }
    }

    @Override
    public void stateChanged(Recording recording) {
    }

    @Override
    public void synced(Recording recording) {
    }

    @Override
    public List<Recording> recover(String athleteId) {
        return List.of();
    }

    @Override
    public boolean keepsPoints() {
        return false;
    }
}
