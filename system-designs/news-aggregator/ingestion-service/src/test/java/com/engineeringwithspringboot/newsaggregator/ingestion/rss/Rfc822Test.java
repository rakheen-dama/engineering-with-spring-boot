package com.engineeringwithspringboot.newsaggregator.ingestion.rss;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** RSS dates as publishers write them (RFC 822), not only the RFC 1123 subset. */
class Rfc822Test {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Tue, 15 Dec 2026 15:00:00 GMT   | 2026-12-15T15:00:00Z",
            "Tue, 15 Dec 2026 10:00:00 EST   | 2026-12-15T15:00:00Z",
            "15 Dec 2026 07:00:00 PST        | 2026-12-15T15:00:00Z",
            "Tue, 15 Dec 26 17:00 +0200      | 2026-12-15T15:00:00Z",
            "Wed, 02 Oct 02 08:00:00 EDT     | 2002-10-02T12:00:00Z",
            "Fri, 31 Dec 99 23:59:59 UT      | 1999-12-31T23:59:59Z",
    })
    void readsWhatRssAllows(String text, String expected) {
        assertThat(Rfc822.parse(text)).isEqualTo(Instant.parse(expected));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"yesterday", "Tue, 32 Dec 2026 10:00:00 GMT", "Tue, 15 Foo 2026 10:00:00 GMT",
            "Tue, 15 Dec 2026 10:00:00 XYZ"})
    void refusesWhatItIsNot(String text) {
        assertThat(Rfc822.parse(text)).isNull();
    }
}
