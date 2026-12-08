package com.engineeringwithspringboot.realtimeupdates.messages;

import java.time.Instant;

/**
 * A committed chat message.
 *
 * @param id  global id (a {@code bigserial})
 * @param seq the cursor a client sends back to ask for "what comes after this". From episode 2 on
 *            it is the room's own gapless counter; for {@code poll-naive} it is the global id.
 */
public record Message(long id, long roomId, long seq, String author, String body, Instant createdAt) {
}
