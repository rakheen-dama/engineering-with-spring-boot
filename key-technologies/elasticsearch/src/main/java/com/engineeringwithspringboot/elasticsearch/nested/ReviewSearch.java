package com.engineeringwithspringboot.elasticsearch.nested;

import java.io.IOException;
import java.util.List;

/** Episode 3: "books that this user rated at least N" - both conditions must hold for the SAME review. */
public interface ReviewSearch {

    String INDEX = "reviewed-books";

    void createIndex() throws IOException;

    void addAll(List<ReviewedBook> books) throws IOException;

    List<String> ratedAtLeast(String user, int minRating) throws IOException;
}
