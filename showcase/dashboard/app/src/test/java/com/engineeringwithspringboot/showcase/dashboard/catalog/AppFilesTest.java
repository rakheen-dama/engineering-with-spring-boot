package com.engineeringwithspringboot.showcase.dashboard.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.dashboard.ApiException;
import com.engineeringwithspringboot.showcase.dashboard.FakeShowcase;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;

class AppFilesTest {

    @Test
    void theQaSummaryIsTheLatestRunParagraphWithItsBadge() {
        var qa = AppFiles.summarize("""
                # QA summary: webhooks

                **Latest runs:** 2026-12-17, after fix round 2: **k3d** 20:52 UTC and
                **local** 21:03 UTC. **8 of 8 journeys pass in both environments.**

                - more
                """);

        assertThat(qa.badge()).isEqualTo("8/8");
        assertThat(qa.date()).isEqualTo("2026-12-17");
        assertThat(qa.summary()).startsWith("**Latest runs:** 2026-12-17").doesNotContain("\n");
    }

    @Test
    void onlyListedDocumentsAreServedAndOnlyFromInsideTheAppsFolder() throws Exception {
        var fake = FakeShowcase.create();
        var files = new AppFiles(new ShowcaseRoot(fake.properties()));

        assertThat(files.available("webhooks")).containsExactly("README", "QA");
        assertThat(files.doc("webhooks", "README")).startsWith("# Hookline");
        assertThatThrownBy(() -> files.doc("webhooks", "../../catalog.yaml")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> files.doc("webhooks", "ORIGIN")).isInstanceOf(ApiException.class);

        // a README that is a symlink to a file outside the app's folder is not served
        Files.createSymbolicLink(fake.repo.resolve("showcase/other/README.md"), fake.repo.resolve("showcase/catalog.yaml"));
        assertThat(files.available("other")).isEmpty();
        assertThatThrownBy(() -> files.doc("other", "README")).isInstanceOf(ApiException.class);
    }

    /** The catalogue asks every app for its QA summary: one oversized QA.md loses that app's summary, nothing else. */
    @Test
    void anOversizedQaFileLosesOnlyItsSummary() throws Exception {
        var fake = FakeShowcase.create();
        var files = new AppFiles(new ShowcaseRoot(fake.properties()));
        Files.writeString(fake.repo.resolve("showcase/webhooks/qa/QA.md"), "x".repeat(1024 * 1024 + 1));

        assertThat(files.qa("webhooks")).isEmpty();
        assertThatThrownBy(() -> files.doc("webhooks", "QA")).isInstanceOf(ApiException.class);
    }

    @Test
    void theLatestReportIsTheNewestWellNamedFolder() throws Exception {
        var fake = FakeShowcase.create();
        var files = new AppFiles(new ShowcaseRoot(fake.properties()));
        var reports = fake.repo.resolve("showcase/webhooks/qa/reports");
        for (var name : new String[] {"2026-12-17-1632-local", "2026-12-17-2303-local", "zzz-not-a-report"}) {
            Files.createDirectories(reports.resolve(name));
            Files.writeString(reports.resolve(name).resolve("report.md"), "# " + name);
        }

        assertThat(files.latestReport("webhooks").folder()).isEqualTo("2026-12-17-2303-local");
        assertThatThrownBy(() -> files.latestReport("other")).isInstanceOf(ApiException.class);
    }
}
