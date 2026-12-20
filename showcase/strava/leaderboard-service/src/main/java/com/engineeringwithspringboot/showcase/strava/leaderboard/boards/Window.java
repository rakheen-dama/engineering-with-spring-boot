package com.engineeringwithspringboot.showcase.strava.leaderboard.boards;

/** What a board covers: the last so many UTC days, today included, or everything. */
enum Window {

    DAY("day", 1), WEEK("week", 7), MONTH("month", 30), ALL_TIME("all-time", 0);

    private final String key;
    private final int days;

    Window(String key, int days) {
        this.key = key;
        this.days = days;
    }

    /** As the API says it. */
    String key() {
        return key;
    }

    int days() {
        return days;
    }

    static Window of(String key) {
        for (var window : values()) {
            if (window.key.equals(key)) {
                return window;
            }
        }
        throw new IllegalArgumentException("no such window");
    }
}
