package com.engineeringwithspringboot.postgres.dm;

import java.util.List;

/**
 * Episode 1: start a direct-message conversation. That is three kinds of row: the thread, one row per
 * participant, and the first message. Either all of them exist afterwards, or none do.
 */
public interface DmThreads {

    /** @return the new thread's id. Throws if Postgres refuses any row (e.g. a participant who is not a user). */
    long start(long senderId, List<Long> recipientIds, String firstMessage);
}
