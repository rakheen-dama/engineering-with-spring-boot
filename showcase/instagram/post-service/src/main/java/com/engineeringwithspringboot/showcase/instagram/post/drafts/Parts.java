package com.engineeringwithspringboot.showcase.instagram.post.drafts;

import com.engineeringwithspringboot.showcase.instagram.post.drafts.Storage.StoredPart;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/** How a file is cut for uploading: parts of 5 MiB (S3's smallest), numbered from 1; only the last may be smaller. */
final class Parts {

    static final long BYTES = 5 * 1024 * 1024;

    private Parts() {
    }

    static int count(long sizeBytes) {
        return Math.toIntExact(Math.ceilDiv(sizeBytes, BYTES));
    }

    static long size(long sizeBytes, int part) {
        return part < count(sizeBytes) ? BYTES : sizeBytes - BYTES * (part - 1);
    }

    /** Storage may have a part that was cut off: it counts as missing. */
    static boolean isWhole(Draft draft, int part, StoredPart stored) {
        return stored != null && stored.bytes() == size(draft.sizeBytes(), part);
    }

    static List<Integer> missing(Draft draft, Map<Integer, StoredPart> stored) {
        return IntStream.rangeClosed(1, draft.parts()).filter(part -> !isWhole(draft, part, stored.get(part))).boxed().toList();
    }
}
