package com.engineeringwithspringboot.strava.phone.recording;

import java.util.List;

/**
 * Episode 4's second ❌ option: record into memory and upload at the end. A dead zone doesn't matter any more; a dead
 * battery does.
 */
public class MemoryRecorder implements Recorder {

    @Override
    public void started(Recording recording) {
    }

    @Override
    public void point(Recording recording) {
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
        return true;
    }
}
