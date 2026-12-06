package com.engineeringwithspringboot.contention.seats;

import com.engineeringwithspringboot.contention.NotFoundException;

public class SeatNotFoundException extends NotFoundException {

    public SeatNotFoundException(String message) {
        super(message);
    }
}
