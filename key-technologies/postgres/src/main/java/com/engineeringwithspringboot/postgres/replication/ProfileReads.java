package com.engineeringwithspringboot.postgres.replication;

/**
 * Episode 9: a user edits their bio (a write: the primary) and then looks at their profile (a read: ideally
 * the replica, which is what replicas are for). The write returns a token the client keeps, e.g. in its
 * session: the primary's WAL position just after the commit.
 */
public interface ProfileReads {

    record Profile(String bio, boolean fromReplica) {
    }

    String updateBio(long userId, String bio);

    /** @param token from this client's last {@link #updateBio}, or null if it has written nothing */
    Profile read(long userId, String token);
}
