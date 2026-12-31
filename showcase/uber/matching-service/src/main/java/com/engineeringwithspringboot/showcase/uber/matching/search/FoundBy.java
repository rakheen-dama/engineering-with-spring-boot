package com.engineeringwithspringboot.showcase.uber.matching.search;

/** How a driver was found, for the dispatcher's screen. Nothing is decided by it. */
public record FoundBy(String region, int shard, int regionsAsked, Integer metres) {
}
