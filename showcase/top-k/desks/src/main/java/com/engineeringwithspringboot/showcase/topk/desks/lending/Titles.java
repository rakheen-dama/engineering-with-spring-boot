package com.engineeringwithspringboot.showcase.topk.desks.lending;

import com.engineeringwithspringboot.showcase.topk.desks.DesksProperties;
import com.engineeringwithspringboot.showcase.topk.desks.OnlyInTheDemo;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * What there is to lend: the titles of the opening figures' file, and how often each was lent before Dueslip. What was lent
 * often then is lent often now.
 */
@OnlyInTheDemo
@Component
public class Titles {

    private static final String LINE = "[A-Za-z0-9][A-Za-z0-9_.:-]{0,63},[1-9][0-9]{0,9}";

    private final Map<String, Long> opening;
    private final List<String> ids;
    private final long[] upTo;                    // the loans of all titles up to this one

    @Autowired
    Titles(DesksProperties properties) {
        this(read(Path.of(properties.openingFigures())));
    }

    Titles(List<String> file) {
        if (file.size() < 2 || !file.getFirst().equals("titleId,loans")) {
            throw new IllegalStateException("OPENING_FIGURES: not a file of titleId,loans");
        }
        var opening = new LinkedHashMap<String, Long>();
        for (var line : file.subList(1, file.size())) {
            var comma = line.indexOf(',');
            if (!line.matches(LINE) || opening.put(line.substring(0, comma), Long.valueOf(line.substring(comma + 1))) != null) {
                throw new IllegalStateException("OPENING_FIGURES: line " + (opening.size() + 1) + " isn't a title of its own and its loans");
            }
        }
        this.opening = Collections.unmodifiableMap(opening);
        this.ids = List.copyOf(opening.keySet());
        this.upTo = opening.values().stream().mapToLong(Long::longValue).toArray();
        Arrays.parallelPrefix(upTo, Long::sum);
    }

    /** Every title, in the file's order, with its opening loans. */
    public Map<String, Long> opening() {
        return opening;
    }

    String any(RandomGenerator random) {
        int found = Arrays.binarySearch(upTo, random.nextLong(upTo[upTo.length - 1]) + 1);
        return ids.get(found < 0 ? -found - 1 : found);
    }

    private static List<String> read(Path file) {
        try {
            return Files.readAllLines(file);
        } catch (IOException e) {
            throw new UncheckedIOException("OPENING_FIGURES can't be read", e);
        }
    }
}
