package com.engineeringwithspringboot.realtimeupdates.messages;

/** What a client sends to post a message. */
public record NewMessage(String author, String body) {
}
