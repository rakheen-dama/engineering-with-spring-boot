package com.engineeringwithspringboot.showcase.topk.toptitles.catalogue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * The titles and authors, from catalogue.csv in the jar; all made up. A file that breaks a rule of contracts/README.md ("The
 * catalogue and the opening figures") ends the start.
 */
@Component
public class Catalogue {

    /** What an id can be, in the catalogue or not. */
    public static final String TITLE_ID = "[A-Za-z0-9][A-Za-z0-9_.:-]{0,63}";
    private static final int TITLE_AT_MOST = 80;
    private static final int AUTHOR_AT_MOST = 60;

    private final Map<String, Book> books = new HashMap<>();

    @Autowired
    Catalogue() throws IOException {
        this(new ClassPathResource("catalogue.csv").getContentAsByteArray());
    }

    Catalogue(byte[] file) throws IOException {
        var lines = Csv.read(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(file)).toString());      // throws if it isn't UTF-8
        if (lines.isEmpty() || !lines.getFirst().equals(List.of("titleId", "title", "author"))) {
            throw new IllegalStateException("catalogue.csv: the first line must be titleId,title,author");
        }
        var titles = new HashSet<String>();
        for (int i = 1; i < lines.size(); i++) {
            var line = lines.get(i);
            check(line.size() == 3, i, "three fields");
            check(line.get(0).matches(TITLE_ID), i, "a title id");
            check(presentable(line.get(1), TITLE_AT_MOST), i, "a title of at most " + TITLE_AT_MOST + " plain characters");
            check(presentable(line.get(2), AUTHOR_AT_MOST), i, "an author of at most " + AUTHOR_AT_MOST + " plain characters");
            check(titles.add(line.get(1)), i, "a title that isn't there yet");
            check(books.put(line.get(0), new Book(line.get(1), line.get(2))) == null, i, "an id that isn't there yet");
        }
    }

    public Book find(String titleId) {
        return books.getOrDefault(titleId, Book.UNKNOWN);
    }

    private static void check(boolean right, int entry, String expected) {
        if (!right) {
            throw new IllegalStateException("catalogue.csv: entry " + entry + " needs " + expected);
        }
    }

    /** No control or direction characters, nor others that nobody sees. */
    private static boolean presentable(String text, int atMost) {
        return !text.isEmpty() && text.equals(text.strip()) && text.codePointCount(0, text.length()) <= atMost
                && text.codePoints().noneMatch(c -> switch (Character.getType(c)) {
                    case Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
                         Character.PRIVATE_USE, Character.SURROGATE, Character.UNASSIGNED -> true;
                    default -> false;
                });
    }
}
