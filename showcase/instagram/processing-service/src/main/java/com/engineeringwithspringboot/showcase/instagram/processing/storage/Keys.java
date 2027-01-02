package com.engineeringwithspringboot.showcase.instagram.processing.storage;

import java.util.Locale;

/** Where a draft's files are (contracts/media.md). Only these names go through Temporal, never a file. */
public final class Keys {

    static final String ALL_WORK = "work/";

    private Keys() {
    }

    public static String upload(String draftId) {
        return "uploads/" + draftId;
    }

    /** In between; gone when the run ends. */
    public static String work(String draftId, String file) {
        return ALL_WORK + draftId + "/" + file;
    }

    public static String chunk(String draftId, int index) {
        return work(draftId, String.format(Locale.ROOT, "chunk-%05d.mkv", index));
    }

    /** Published: the edge shows it to whoever knows its address. */
    public static String media(String draftId, String file) {
        return "media/" + draftId + "/" + file;
    }
}
