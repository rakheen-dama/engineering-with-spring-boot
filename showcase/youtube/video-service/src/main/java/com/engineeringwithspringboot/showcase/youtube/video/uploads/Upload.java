package com.engineeringwithspringboot.showcase.youtube.video.uploads;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A clip while its file is on the way, as its row has it. {@code uploadId} is storage's name for it: never shown. */
record Upload(UUID id, String title, String summary, long sizeBytes, String fingerprint, String uploadId) {

    int parts() {
        return Parts.count(sizeBytes);
    }

    /** The parts that storage hasn't got, or not in full. */
    List<Integer> missing(Map<Integer, Storage.StoredPart> stored) {
        var missing = new ArrayList<Integer>();
        for (int part = 1; part <= parts(); part++) {
            if (!isWhole(part, stored.get(part))) {
                missing.add(part);
            }
        }
        return missing;
    }

    boolean isWhole(int part, Storage.StoredPart stored) {
        return stored != null && stored.bytes() == Parts.size(sizeBytes, part);
    }
}
