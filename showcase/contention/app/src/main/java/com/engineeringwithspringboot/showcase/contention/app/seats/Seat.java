package com.engineeringwithspringboot.showcase.contention.app.seats;

/** @param free whether it could be taken when it was read: not sold, and no live hold on it */
public record Seat(long id, int rowIndex, String row, int number, boolean free) {

    public String label() {
        return row + number;
    }
}
