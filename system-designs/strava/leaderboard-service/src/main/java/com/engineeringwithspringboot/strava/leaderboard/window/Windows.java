package com.engineeringwithspringboot.strava.leaderboard.window;

import com.engineeringwithspringboot.strava.leaderboard.board.Entry;
import com.engineeringwithspringboot.strava.leaderboard.effort.Effort;
import java.time.LocalDate;
import java.util.List;

/** Episode 12: the board of the last few days. */
public interface Windows {

    /** An effort was saved, changed or deleted; here is how it stands now. */
    void applied(Effort effort);

    /** The furthest over {@code days} UTC days up to and including {@code last}. */
    List<Entry> top(String type, String region, LocalDate last, int days, int k);
}
