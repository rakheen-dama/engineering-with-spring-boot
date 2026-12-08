package com.engineeringwithspringboot.elasticsearch.refresh;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.elasticsearch.ElasticsearchIntegrationTest;
import com.engineeringwithspringboot.elasticsearch.EsStats;
import com.engineeringwithspringboot.elasticsearch.Race;
import com.engineeringwithspringboot.elasticsearch.basics.Book;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@ElasticsearchIntegrationTest
public abstract class FreshWritesContractTest {

    static final int WRITERS = 200;

    @Autowired Map<String, FreshWrites> strategies;
    @Autowired EsStats stats;

    protected abstract String strategy();

    FreshWrites writes() {
        return strategies.get(strategy());
    }

    static Book book(String id) {
        return new Book(id, "Book " + id, "Author", "", 9.99, LocalDate.of(2024, 1, 1), List.of("fiction"));
    }

    @BeforeEach
    void freshIndex() throws Exception {
        writes().createIndex();
    }

    @Test
    void aSavedBookIsReadableAsSoonAsSaveReturns() throws Exception {
        for (int i = 0; i < 5; i++) {
            var id = "listed-" + i;
            writes().save(book(id));
            assertThat(writes().find(id)).as("read straight after saving %s", id).isPresent();
        }
    }

    @Test
    void concurrentWritersShareRefreshes() throws Exception {
        long before = stats.externalRefreshes(FreshWrites.INDEX);

        Race.run(WRITERS, w -> writes().save(book("burst-" + w)));

        long refreshes = stats.externalRefreshes(FreshWrites.INDEX) - before;
        assertThat(refreshes)
                .as("refresh.external_total for %d concurrent writes (segments now: %d)",
                        WRITERS, stats.segments(FreshWrites.INDEX))
                .isLessThan(WRITERS / 10);
    }
}
