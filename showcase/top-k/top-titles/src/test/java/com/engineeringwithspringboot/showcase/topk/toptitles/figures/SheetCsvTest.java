package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SheetCsvTest {

    @ParameterizedTest
    @CsvSource(quoteCharacter = '|', value = {
            "Kelp, Kelp", "=1+1, '=1+1", "+44, '+44", "-x, '-x", "@home, '@home", "a=b, a=b", "Say \"no\", |\"Say \"\"no\"\"\"|",
            "|Soup, Mostly|, |\"Soup, Mostly\"|", "|=1,2|, |\"'=1,2\"|", "Zoë, Zoë"})
    void whatASpreadsheetMakesOfIt(String title, String field) {
        assertThat(SheetCsv.text(title)).isEqualTo(field);
    }
}
