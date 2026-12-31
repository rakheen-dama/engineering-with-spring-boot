package com.engineeringwithspringboot.showcase.topk.desks.books;

import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** Who can hand in: nobody while the line is cut, and not the van while it is out of reach. */
public record Reach(boolean lineCut, boolean vanAway) {

    public static final String VAN = "van-1";
    /** Every desk there is, {@code desk-01} to {@code desk-40} and the van. */
    public static final List<String> DESKS =
            Stream.concat(IntStream.rangeClosed(1, 40).mapToObj("desk-%02d"::formatted), Stream.of(VAN)).toList();

    public boolean reaches(String deskId) {
        return !lineCut && !(vanAway && deskId.equals(VAN));
    }
}
