package com.engineeringwithspringboot.topk.counter.consume;

/** A view as polled: where it came from, which request copy it belongs to (episode 11), and what it adds to. */
public record Polled(int partition, long offset, Copy copy, Key key) {
}
