package com.engineeringwithspringboot.contention;

public class EventNotFoundException extends NotFoundException {

    public EventNotFoundException(long eventId) {
        super("Event %d not found".formatted(eventId));
    }
}
