package com.engineeringwithspringboot.strava.phone.recording;

import java.util.List;

/** Episode 4: what happens to each point and button press, beyond the recording in memory. */
public interface Recorder {

    void started(Recording recording);

    /** The last point of the recording is new. */
    void point(Recording recording);

    /** The last state of the recording is new. */
    void stateChanged(Recording recording);

    /** The server has all of it: the phone may forget it. */
    void synced(Recording recording);

    /** The app was started again after the phone died: everything that can still be found of an athlete's. */
    List<Recording> recover(String athleteId);

    /** Whether the recording in memory is the copy to upload at the end; false if its points were sent already. */
    boolean keepsPoints();
}
