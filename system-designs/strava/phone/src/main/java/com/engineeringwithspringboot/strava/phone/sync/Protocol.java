package com.engineeringwithspringboot.strava.phone.sync;

import com.engineeringwithspringboot.strava.phone.recording.GpsPoint;
import com.engineeringwithspringboot.strava.phone.recording.Recording;
import java.util.List;
import java.util.OptionalInt;

/** Episode 5: the requests that save an activity. Each may throw {@link SyncException}, and is then sent again. */
public interface Protocol {

    void start(Recording recording);

    /** @param first the position of the first of these points in the recording */
    void points(Recording recording, int first, List<GpsPoint> points);

    /** Empty when the activity is saved; otherwise the position of the first point the server doesn't have. */
    OptionalInt complete(Recording recording);
}
