package com.engineeringwithspringboot.showcase.youtube.video.support;

import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/** A clip's id in a path. Anything that can't be one names nothing: not found, like an id nobody has. */
public final class ClipId {

    private static final Pattern CANONICAL = Pattern.compile("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");

    private ClipId() {
    }

    public static UUID of(String text) {
        return read(text).orElseThrow(ClipId::notFound);
    }

    public static Optional<UUID> read(String text) {
        return CANONICAL.matcher(text).matches() ? Optional.of(UUID.fromString(text)) : Optional.empty();
    }

    /** The same words whether there is no such clip, or it isn't the caller's. */
    public static NotFound notFound() {
        return new NotFound("there is no such clip");
    }
}
