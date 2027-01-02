package com.engineeringwithspringboot.showcase.instagram.processing.media;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.time.Duration;
import java.util.Locale;

/** Why a file won't become a post, and what its sender is told: nothing else is ever shown (contracts/media.md). */
public enum Reason {
    NOT_A_PHOTO("This isn't a photo we can read. JPEG, PNG and WebP work, without animation."),
    HEIC("This photo is in Apple's HEIC format, which we can't read. Export it as JPEG, or set the iPhone's camera to \"Most Compatible\"."),
    NOT_A_VIDEO("This isn't a video we can read."),
    NO_PICTURE("There is only sound in this file, no picture."),
    TOO_LONG("This video is longer than %s."),
    PICTURE_TOO_LARGE("This video is larger than 1920 × 1080."),
    TOO_DEMANDING("This file needs more time or memory than we give one post."),
    DAMAGED("Part of this file can't be read."),
    GAVE_UP("Something on our side kept going wrong with this file. Please post it again.");

    private final String text;

    Reason(String text) {
        this.text = text;
    }

    @JsonCreator
    public static Reason of(String key) {
        return valueOf(key.toUpperCase(Locale.ROOT).replace('-', '_'));
    }

    @JsonValue
    public String key() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /** @param photo else a video */
    public String text(boolean photo, Duration maxLength) {
        if (photo && this == PICTURE_TOO_LARGE) {
            return "This photo is too large: 50 megapixels and 16,000 pixels on a side at most.";
        }
        var limit = maxLength.toSecondsPart() == 0 ? maxLength.toMinutes() + " minutes" : maxLength.toSeconds() + " seconds";
        return text.formatted(limit.equals("1 minutes") ? "1 minute" : limit);
    }
}
