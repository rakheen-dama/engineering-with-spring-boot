package com.engineeringwithspringboot.topk.systemtests.support;

import java.time.Instant;

/** A view the test sends: as a player would (contracts/openapi/view-ingest.yaml). */
public record View(String videoId, String viewerId, Instant viewedAt) {
}
