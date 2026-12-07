package com.engineeringwithspringboot.scalingwrites.engagement;

/** What the caller was promised. */
public enum WriteResult {
    /** Committed to Postgres before we answered. */
    STORED,
    /** Durably queued (Kafka acknowledged it); it will reach Postgres shortly. */
    ACCEPTED,
    /** Dropped on purpose to protect the system. Only ever used for low-value writes (views). */
    SHED
}
