package com.engineeringwithspringboot.contention.seats;

import java.util.regex.Pattern;

/** "A15" -> row "A", seat 15. */
public record SeatLabel(String row, int number) {

    private static final Pattern FORMAT = Pattern.compile("([A-Z])(\\d+)");

    public static SeatLabel parse(String label) {
        var matcher = FORMAT.matcher(label.trim().toUpperCase());
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Seat label must look like A15, got '%s'".formatted(label));
        }
        return new SeatLabel(matcher.group(1), Integer.parseInt(matcher.group(2)));
    }

    @Override
    public String toString() {
        return row + number;
    }
}
