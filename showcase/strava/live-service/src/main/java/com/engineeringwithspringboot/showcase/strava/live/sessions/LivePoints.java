package com.engineeringwithspringboot.showcase.strava.live.sessions;

import com.engineeringwithspringboot.showcase.strava.live.support.InvalidInput;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.List;

/** Points as columns of the same length (contracts/recording.md, "Points"). */
record LivePoints(
        @NotNull(message = "is required") @Schema(description = "the point's place in the recording, from 0") int[] seq,
        @NotNull(message = "is required") double[] lat,
        @NotNull(message = "is required") double[] lon,
        @NotNull(message = "is required") @Schema(description = "milliseconds since 1970") long[] at) {

    private static final int AT_MOST = 100;
    private static final int LONGEST_RECORDING = 50_000;

    /** Once the columns are there. */
    void check() {
        if (seq.length > AT_MOST) {
            throw new InvalidInput("points", "must be " + AT_MOST + " at most");
        }
        if (lat.length != seq.length || lon.length != seq.length || at.length != seq.length) {
            throw new InvalidInput("points", "must be columns of the same length");
        }
        for (int i = 0; i < seq.length; i++) {
            check(seq[i] >= 0, "seq", i, "must not be negative");
            check(seq[i] < LONGEST_RECORDING, "seq", i, "must be below " + LONGEST_RECORDING);
            check(Math.abs(lat[i]) <= 90, "lat", i, "must be between -90 and 90");
            check(Math.abs(lon[i]) <= 180, "lon", i, "must be between -180 and 180");
            check(at[i] >= 0, "at", i, "must not be negative");
        }
    }

    private static void check(boolean fine, String column, int i, String message) {
        if (!fine) {
            throw new InvalidInput("points." + column + "[" + i + "]", message);
        }
    }

    /** As they are kept in Redis: {@code seq|lat|lon|at}. */
    List<String> members() {
        var members = new ArrayList<String>(seq.length);
        for (int i = 0; i < seq.length; i++) {
            members.add(seq[i] + "|" + lat[i] + "|" + lon[i] + "|" + at[i]);
        }
        return members;
    }

    static LivePoints of(List<String> members) {
        int n = members.size();
        var points = new LivePoints(new int[n], new double[n], new double[n], new long[n]);
        for (int i = 0; i < n; i++) {
            var parts = members.get(i).split("\\|");
            points.seq[i] = Integer.parseInt(parts[0]);
            points.lat[i] = Double.parseDouble(parts[1]);
            points.lon[i] = Double.parseDouble(parts[2]);
            points.at[i] = Long.parseLong(parts[3]);
        }
        return points;
    }
}
