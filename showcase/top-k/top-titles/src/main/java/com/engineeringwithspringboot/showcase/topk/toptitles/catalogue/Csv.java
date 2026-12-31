package com.engineeringwithspringboot.showcase.topk.toptitles.catalogue;

import java.util.ArrayList;
import java.util.List;

/** Reads CSV as in RFC 4180: a field in quotes may hold commas, line breaks and doubled quotes. */
final class Csv {

    private final String text;
    private int at;

    private Csv(String text) {
        this.text = text;
    }

    static List<List<String>> read(String text) {
        var csv = new Csv(text);
        var lines = new ArrayList<List<String>>();
        while (csv.at < text.length()) {
            lines.add(csv.line());
        }
        return lines;
    }

    private List<String> line() {
        var fields = new ArrayList<String>();
        fields.add(field());
        while (next(',')) {
            fields.add(field());
        }
        next('\r');
        if (!next('\n') && at < text.length()) {
            throw new IllegalStateException("not CSV: something follows a closing quote, or a line doesn't end properly");
        }
        return fields;
    }

    private String field() {
        if (!next('"')) {
            int from = at;
            while (at < text.length() && ",\r\n".indexOf(text.charAt(at)) < 0) {
                at++;
            }
            return text.substring(from, at);
        }
        var field = new StringBuilder();
        while (at < text.length()) {
            char c = text.charAt(at++);
            if (c != '"') {
                field.append(c);
            } else if (next('"')) {
                field.append('"');
            } else {
                return field.toString();
            }
        }
        throw new IllegalStateException("not CSV: a quote isn't closed");
    }

    private boolean next(char c) {
        if (at < text.length() && text.charAt(at) == c) {
            at++;
            return true;
        }
        return false;
    }
}
