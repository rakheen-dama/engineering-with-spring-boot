package com.engineeringwithspringboot.elasticsearch.pagination;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.elasticsearch.ElasticsearchIntegrationTest;
import com.engineeringwithspringboot.elasticsearch.EsStats;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

@ElasticsearchIntegrationTest
public abstract class PagerContractTest {

    @Autowired Map<String, Pager> strategies;
    @Autowired Catalog catalog;
    @Autowired EsStats stats;

    protected abstract String strategy();

    Pager pager() {
        return strategies.get(strategy());
    }

    @BeforeEach
    void emptyCatalog() throws Exception {
        catalog.createIndex();
    }

    @Test
    void walksEveryBookPastTenThousand() throws Exception {
        catalog.seed(0, 10_500);

        var ids = pager().walk(1_000, page -> { });

        assertThat(ids).as("books seen walking 10,500 in pages of 1,000").hasSize(10_500).doesNotHaveDuplicates();
    }

    @Test
    void theWalkSeesTheCatalogueAsItWasWhenItBegan() throws Exception {
        catalog.seed(0, 1_000);
        var atStart = IntStream.range(0, 1_000).mapToObj(Catalog::id).toList();

        var ids = pager().walk(100, page -> {
            if (page != 0) return;
            // While we read page 2, the shop keeps changing:
            catalog.save(IntStream.range(5_000, 5_050)
                    .mapToObj(i -> new PagedBook(Catalog.id(i), "New " + i, i)).toList()); // new books, sort last
            catalog.save(List.of(new PagedBook(Catalog.id(900), "Repriced", 5)));        // moves behind the bookmark
        });

        assertThat(ids).as("every book that existed when the walk began, once each").doesNotHaveDuplicates()
                .containsExactlyInAnyOrderElementsOf(atStart);
    }

    @Test
    void leavesNoSearchContextOpen() throws Exception {
        catalog.seed(0, 300);

        pager().walk(100, page -> { });

        assertThat(stats.openSearchContexts()).as("indices.search.open_contexts after the walk").isZero();
    }
}
