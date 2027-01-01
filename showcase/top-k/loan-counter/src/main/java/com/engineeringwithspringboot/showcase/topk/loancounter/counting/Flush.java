package com.engineeringwithspringboot.showcase.topk.loancounter.counting;

import java.util.Collection;

/** What is written to one shard in one go: loans, and how far that brings each of its partitions. */
public record Flush(Collection<Step> steps, Collection<CopyPart> copies, Collection<Unreadable> unreadable) {
}
