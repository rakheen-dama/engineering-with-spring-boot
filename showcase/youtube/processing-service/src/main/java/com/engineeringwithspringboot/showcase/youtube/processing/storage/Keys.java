package com.engineeringwithspringboot.showcase.youtube.processing.storage;

import java.util.Locale;

/** Where a clip's files are (contracts/storage.md). Only these names go through Temporal, never a file. */
public final class Keys {

    private Keys() {
    }

    public static String upload(String clipId) {
        return "uploads/" + clipId;
    }

    /** In between; gone when the run ends. */
    public static String work(String clipId, String file) {
        return "work/" + clipId + "/" + file;
    }

    public static String chunk(String clipId, int index) {
        return work(clipId, String.format(Locale.ROOT, "chunk-%05d.mkv", index));
    }

    /** Published: the edge shows it to whoever has a signed address. */
    public static String media(String clipId, String file) {
        return "media/" + clipId + "/" + file;
    }
}
