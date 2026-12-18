package com.engineeringwithspringboot.showcase.contention.app.seats;

import java.util.regex.Pattern;

/** "A15" is row A, seat 15. Rows past Z go on as AA, AB, ... */
public record SeatLabel(String row, int number) {

    public static final String PATTERN = "[A-Z]{1,2}[0-9]{1,3}";
    public static final String MESSAGE = "must be a seat like A15";

    private static final Pattern PARTS = Pattern.compile("([A-Z]{1,2})([0-9]{1,3})");

    public static SeatLabel parse(String label) {
        var parts = PARTS.matcher(label);
        if (!parts.matches()) {
            throw new IllegalArgumentException("'%s' %s".formatted(label, MESSAGE));
        }
        return new SeatLabel(parts.group(1), Integer.parseInt(parts.group(2)));
    }

    /** The label of the n-th row, counted from 1: A to Z, then AA, AB, ... */
    public static String rowLabel(int index) {
        var label = new StringBuilder();
        for (int rest = index; rest > 0; rest = (rest - 1) / 26) {
            label.insert(0, (char) ('A' + (rest - 1) % 26));
        }
        return label.toString();
    }

    @Override
    public String toString() {
        return row + number;
    }
}
