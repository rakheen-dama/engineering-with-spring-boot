package com.engineeringwithspringboot.showcase.youtube.video.positions;

import com.engineeringwithspringboot.showcase.youtube.video.support.ClipId;
import java.util.Optional;
import java.util.UUID;

/** Whose position, in which clip. */
record Place(String person, UUID clip) {

    /** Its name in Redis: {@code <clip id>:<person>}. */
    String member() {
        return clip + ":" + person;
    }

    static Optional<Place> read(String member) {
        int colon = member.indexOf(':');
        return colon < 0 ? Optional.empty()
                : ClipId.read(member.substring(0, colon)).map(clip -> new Place(member.substring(colon + 1), clip));
    }
}
