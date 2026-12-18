package com.engineeringwithspringboot.showcase.youtube.processing.media;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.time.Duration;
import java.util.Locale;

/** Why a file won't become a clip, and how the maker is told: nothing else is ever shown (contracts/README.md). */
public enum Reason {
    NOT_A_VIDEO("This isn't a video we can read."),
    NO_PICTURE("There is only sound in this file, no picture."),
    TOO_LONG("This is longer than %s."),
    PICTURE_TOO_LARGE("The picture is larger than 1920 × 1080."),
    TOO_DEMANDING("This file needs more time or memory than we give one clip."),
    DAMAGED("The file begins well, but part of it can't be read."),
    GAVE_UP("Something on our side kept going wrong with this clip. Please upload it again.");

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

    public String text(Duration maxLength) {
        var limit = maxLength.toSecondsPart() == 0 ? maxLength.toMinutes() + " minutes" : maxLength.toSeconds() + " seconds";
        return text.formatted(limit.equals("1 minutes") ? "1 minute" : limit);
    }
}
