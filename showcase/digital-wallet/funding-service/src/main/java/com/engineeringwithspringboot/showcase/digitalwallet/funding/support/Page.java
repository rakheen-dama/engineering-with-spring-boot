package com.engineeringwithspringboot.showcase.digitalwallet.funding.support;

import java.util.List;
import java.util.function.Function;

/** One page of a list; {@code nextCursor} is null on the last. */
public record Page<T>(List<T> items, String nextCursor) {

    /** From {@code limit + 1} rows: the extra one only says that there is another page. */
    public static <T> Page<T> of(List<T> rows, int limit, Function<T, String> cursor) {
        if (rows.size() <= limit) {
            return new Page<>(rows, null);
        }
        var items = List.copyOf(rows.subList(0, limit));
        return new Page<>(items, cursor.apply(items.getLast()));
    }

    public <R> Page<R> map(Function<T, R> view) {
        return new Page<>(items.stream().map(view).toList(), nextCursor);
    }
}
