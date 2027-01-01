package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

import java.nio.charset.StandardCharsets;

/** A sheet as a file (contracts/openapi/board.yaml): quoted as in RFC 4180. */
final class SheetCsv {

    private static final String END = "\r\n";

    private SheetCsv() {
    }

    static byte[] of(SheetAnswer sheet) {
        var csv = new StringBuilder("rank,titleId,title,author,loans" + END);
        for (var row : sheet.titles()) {
            csv.append(row.rank()).append(',').append(row.titleId()).append(',').append(text(row.title())).append(',').append(text(row.author()))
                    .append(',').append(row.loans()).append(END);
        }
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    static String text(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        var harmless = "=+-@".indexOf(text.charAt(0)) >= 0 ? "'" + text : text;       // else a spreadsheet takes it for a formula
        return harmless.matches("[^\",\r\n]*") ? harmless : '"' + harmless.replace("\"", "\"\"") + '"';
    }
}
