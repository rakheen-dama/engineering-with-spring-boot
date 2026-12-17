package com.engineeringwithspringboot.showcase.dashboard.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.dashboard.FakeShowcase;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class CatalogTest {

    @Test
    void theRealCatalogueParses() throws Exception {
        var contents = Catalog.parse(Files.readString(Path.of("../../catalog.yaml")));

        assertThat(contents.repoUrl()).isEqualTo("https://github.com/rakheen-dama/engineering-with-spring-boot");
        assertThat(contents.portBase()).isEqualTo(31100);
        assertThat(contents.apps()).hasSizeGreaterThanOrEqualTo(13);
        var webhooks = contents.app("webhooks").orElseThrow();
        assertThat(webhooks.source()).isEqualTo("system-designs/webhooks");
        assertThat(webhooks.status()).isEqualTo("done");
    }

    @Test
    void unknownKeysAreIgnoredAndIdsThatAreNotIdsAreSkipped() {
        var fake = FakeShowcase.create();
        var catalog = new Catalog(new ShowcaseRoot(fake.properties()));

        assertThat(catalog.contents().apps()).extracting(Catalog.App::id)
                .containsExactly("webhooks", "other", "planned", "escape");
        assertThat(catalog.app("../etc")).isEmpty();
        assertThat(catalog.app("WEBHOOKS")).isEmpty();
        assertThat(catalog.app(null)).isEmpty();
    }

    @Test
    void aChangedCatalogueIsReadAgain() throws Exception {
        var fake = FakeShowcase.create();
        var catalog = new Catalog(new ShowcaseRoot(fake.properties()));
        assertThat(catalog.app("added")).isEmpty();

        var file = fake.repo.resolve("showcase/catalog.yaml");
        Files.writeString(file, Files.readString(file) + "  - id: added\n    title: Added\n");
        Files.setLastModifiedTime(file, FileTime.from(Instant.now().plusSeconds(5)));

        assertThat(catalog.app("added")).isPresent();
    }
}
