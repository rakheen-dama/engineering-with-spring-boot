package com.engineeringwithspringboot.youtube.systemtests.measure;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** A Markdown table, printed and written to build/measurements/<name>.md. */
final class Table {

    private final String name;
    private final List<String> lines = new ArrayList<>();

    Table(String name, String title, String... columns) {
        this.name = name;
        lines.add("### " + title);
        lines.add("");
        lines.add("| " + String.join(" | ", columns) + " |");
        lines.add("|" + "---|".repeat(columns.length));
    }

    void row(Object... cells) {
        var text = new ArrayList<String>();
        for (var cell : cells) {
            text.add(String.valueOf(cell));
        }
        lines.add("| " + String.join(" | ", text) + " |");
    }

    void note(String note) {
        lines.add("");
        lines.add(note);
    }

    void write() {
        var text = String.join("\n", lines) + "\n";
        System.out.println(text);
        try {
            var dir = Path.of(System.getProperty("ewsb.measurements", "build/measurements"));
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(name + ".md"), text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
