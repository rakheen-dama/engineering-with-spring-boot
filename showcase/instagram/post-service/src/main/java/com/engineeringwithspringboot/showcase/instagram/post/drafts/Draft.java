package com.engineeringwithspringboot.showcase.instagram.post.drafts;

import com.engineeringwithspringboot.showcase.instagram.post.posts.Kind;
import java.time.Instant;
import java.util.Set;

/**
 * An upload, from its announcement on. It is never changed here: {@link DraftTable} writes, and gives back what is there then.
 *
 * @param partsReported how many parts its owner has reported; what has really arrived, storage knows
 * @param version       one more with every change
 * @param runs          how many runs of processing were told yes; {@code runIds} are theirs
 */
record Draft(String id, String owner, Status status, Kind kind, String caption, long sizeBytes, String fingerprint, String uploadId,
             int partsReported, Instant createdAt, Instant changedAt, Instant uploadedAt, Instant closedAt, int version, int runs,
             Set<String> runIds, String reason, String refusalText, String postId) {

    int parts() {
        return Parts.count(sizeBytes);
    }
}
