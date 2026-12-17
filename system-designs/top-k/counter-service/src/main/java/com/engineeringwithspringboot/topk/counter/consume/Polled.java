package com.engineeringwithspringboot.topk.counter.consume;

/** A view as polled: where it came from, and what it adds to. */
public record Polled(int partition, long offset, Key key) {
}
