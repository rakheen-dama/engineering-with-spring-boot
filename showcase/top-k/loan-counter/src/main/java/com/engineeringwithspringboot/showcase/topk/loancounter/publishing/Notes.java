package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/** How many there are, and the latest of them, the latest first. */
record Notes<T extends Notes.Note>(long count, List<T> latest) {

    static final int LATEST = 20;

    interface Note {
        Instant noted();
    }

    static <T extends Note> Notes<T> of(Collection<Notes<T>> shards) {
        return new Notes<>(shards.stream().mapToLong(Notes::count).sum(), shards.stream().flatMap(notes -> notes.latest().stream())
                .sorted(Comparator.comparing(Note::noted).reversed()).limit(LATEST).toList());
    }
}
