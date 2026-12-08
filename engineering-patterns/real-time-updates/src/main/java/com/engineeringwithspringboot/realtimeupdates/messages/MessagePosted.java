package com.engineeringwithspringboot.realtimeupdates.messages;

/** Raised inside the posting transaction; the fan-out only acts on it after commit. */
public record MessagePosted(Message message) {
}
