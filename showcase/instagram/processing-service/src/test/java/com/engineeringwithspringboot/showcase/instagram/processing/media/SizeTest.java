package com.engineeringwithspringboot.showcase.instagram.processing.media;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class SizeTest {

    /** contracts/vectors/variants.json */
    @Test
    void theWidthsOfTheContract() throws IOException {
        var cases = JsonMapper.builder().build().readTree(Files.readString(Path.of("../contracts/vectors/variants.json"))).path("cases");
        assertThat(cases.size()).isGreaterThan(10);
        for (var one : cases) {
            var photo = new Photo(Format.JPEG, one.path("width").asInt(), one.path("height").asInt(), one.path("orientation").asInt(),
                    false, false, false, null);
            var expected = new ArrayList<Size>();
            one.path("published").forEach(s -> expected.add(new Size(s.get(0).asInt(), s.get(1).asInt())));
            assertThat(photo.sizes()).as("%s", one).isEqualTo(expected);
        }
    }

    @Test
    void aLineOnePixelWideStillFitsIntoAFile() {
        assertThat(Size.of(1, 16_000)).isEqualTo(List.of(new Size(2, 16_000)));
    }

    @Test
    void aPreviewKeepsItsShapeAndIsNeverNothing() {
        assertThat(new Size(1080, 810).within(24)).isEqualTo(new Size(24, 18));
        assertThat(new Size(1080, 6).within(24)).isEqualTo(new Size(24, 1));
        assertThat(new Size(2, 2).within(24)).as("not larger than the picture").isEqualTo(new Size(2, 2));
    }
}
