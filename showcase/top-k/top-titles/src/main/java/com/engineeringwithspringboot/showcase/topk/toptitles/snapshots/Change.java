package com.engineeringwithspringboot.showcase.topk.toptitles.snapshots;

/** A record of the topic. No {@code json}: a tombstone, the snapshot isn't listed any more. */
record Change(String key, long revision, String json) {

    static final String BOARD = "board:";

    boolean isBoard() {
        return json != null && key.startsWith(BOARD);
    }
}
