package com.engineeringwithspringboot.elasticsearch.refresh;

import com.engineeringwithspringboot.elasticsearch.basics.Book;

import java.io.IOException;
import java.util.Optional;

/** Episode 4: save a book, then read it straight back - the "I just listed it, where is it?" flow. */
public interface FreshWrites {

    String INDEX = "fresh-books";

    void createIndex() throws IOException;

    void save(Book book) throws IOException;

    /** The read the app does right after saving. */
    Optional<Book> find(String id) throws IOException;
}
