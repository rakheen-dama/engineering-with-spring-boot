package com.engineeringwithspringboot.showcase.topk.toptitles.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;

/** contracts/README.md, "The catalogue and the opening figures". */
class CatalogueTest {

    private static final String HEADER = "titleId,title,author\n";

    @Test
    void ourOwnHasTheContractsTitlesInItsOrder() throws IOException {
        var catalogue = new Catalogue();
        var ours = Csv.read(new ClassPathResource("catalogue.csv").getContentAsString(StandardCharsets.UTF_8));
        List<String> ids;
        try (var lines = Files.lines(Path.of("../contracts/data/opening.csv"))) {
            ids = lines.skip(1).map(line -> line.split(",")[0]).toList();
        }
        assertThat(ids).hasSize(600);
        assertThat(ours.stream().skip(1).map(List::getFirst)).containsExactlyElementsOf(ids);
        assertThat(catalogue.find("hw-0112")).isEqualTo(new Book("The Salt Orchard", "Ines Marlowe"));
        assertThat(catalogue.find("hw-0006").title()).isEqualTo("Soup, Mostly");
        assertThat(catalogue.find("qa-1-a")).isEqualTo(new Book(null, null));
    }

    @Test
    void quotes() throws IOException {
        var book = catalogue(HEADER + "a,\"Say \"\"no\"\", twice\",Zoë\r\nb,Other,\"X\"").find("a");
        assertThat(book).isEqualTo(new Book("Say \"no\", twice", "Zoë"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "a,T,A\n", "titleId,title\n", HEADER + "a,T\n", HEADER + "a,T,A,B\n", HEADER + "a,,A\n", HEADER + "a,T,\n", HEADER + "-a,T,A\n",
            HEADER + "a,T,A\na,U,B\n", HEADER + "a,T,A\nb,T,B\n", HEADER + "a, T,A\n", HEADER + "a,T\u202Ex,A\n", HEADER + "a,T\u200Fx,A\n", HEADER + "a,T\tx,A\n",
            HEADER + "a,T,A\u0007\n", HEADER + "a,\"T\nx\",A\n", HEADER + "a,\"T,A\n", HEADER + "a,\"T\"x,A\n", HEADER + "\na,T,A\n", "\uFEFF" + HEADER + "a,T,A\n"})
    void aFileThatBreaksARule(String file) {
        assertThatThrownBy(() -> catalogue(file)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void lengths() throws IOException {
        catalogue(HEADER + "a," + "é".repeat(80) + "," + "é".repeat(60));
        assertThatThrownBy(() -> catalogue(HEADER + "a," + "é".repeat(81) + ",A")).hasMessageContaining("80");
        assertThatThrownBy(() -> catalogue(HEADER + "a,T," + "é".repeat(61))).hasMessageContaining("60");
    }

    @Test
    void notUtf8() {
        assertThatThrownBy(() -> new Catalogue((HEADER + "a,T\u00e9,A").getBytes(StandardCharsets.ISO_8859_1))).isInstanceOf(CharacterCodingException.class);
    }

    private static Catalogue catalogue(String file) throws IOException {
        return new Catalogue(file.getBytes(StandardCharsets.UTF_8));
    }
}
