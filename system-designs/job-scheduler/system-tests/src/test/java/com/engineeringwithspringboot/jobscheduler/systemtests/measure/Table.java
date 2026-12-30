package com.engineeringwithspringboot.jobscheduler.systemtests.measure;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.stream.Collectors;

/** A Markdown table, printed and written to build/measurements/. */
final class Table {

    private final StringBuilder text = new StringBuilder();

    Table(String... header) {
        row((Object[]) header);
        text.append("|").append("---|".repeat(header.length)).append('\n');
    }

    Table row(Object... cells) {
        text.append(Arrays.stream(cells).map(String::valueOf).collect(Collectors.joining(" | ", "| ", " |")))
                .append('\n');
        return this;
    }

    void write(String name) throws IOException {
        var folder = Path.of(System.getProperty("ewsb.measurements"));
        Files.createDirectories(folder);
        Files.writeString(folder.resolve(name + ".md"), text);
        System.out.println("\n" + name + "\n" + text);
    }
}
