package com.engineeringwithspringboot.elasticsearch.mapping;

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
public abstract class ListingMappingContractTest {

    @Autowired Map<String, ListingIndex> strategies;
    @Autowired EsStats stats;

    protected abstract String strategy();

    ListingIndex index() {
        return strategies.get(strategy());
    }

    @BeforeEach
    void freshIndex() throws Exception {
        index().createIndex();
    }

    @Test
    void exactAuthorFilterFindsTheBook() throws Exception {
        index().addAll(List.of(
                new Listing("1", "The Great Gatsby", "F. Scott Fitzgerald", Map.of("edition", "first")),
                new Listing("2", "Tender Is the Night", "F. Scott Fitzgerald", Map.of()),
                new Listing("3", "Great Expectations", "Charles Dickens", Map.of())));

        assertThat(index().byAuthor("F. Scott Fitzgerald"))
                .as("a term filter on the author's exact name")
                .containsExactlyInAnyOrder("1", "2");
        assertThat(index().byAttribute("edition", "first")).containsExactly("1");
    }

    @Test
    void newSellerAttributesDoNotGrowTheMapping() throws Exception {
        index().addAll(List.of(new Listing("0", "Dune", "Frank Herbert", Map.of("edition", "first"))));
        int before = stats.mappedFields(ListingIndex.INDEX);

        index().addAll(IntStream.range(1, 51)
                .mapToObj(i -> new Listing(String.valueOf(i), "Dune", "Frank Herbert", Map.of("seller_note_" + i, "yes")))
                .toList());

        assertThat(stats.mappedFields(ListingIndex.INDEX))
                .as("fields in GET /listings/_mapping after 50 new attribute keys (was %d)", before)
                .isEqualTo(before);
    }

    @Test
    void thousandsOfDistinctAttributeKeysAreAllAccepted() throws Exception {
        var listings = IntStream.range(0, 1_200)
                .mapToObj(i -> new Listing(String.valueOf(i), "Dune", "Frank Herbert", Map.of("attr_" + i, "yes")))
                .toList();

        index().addAll(listings); // throws RejectedListings if Elasticsearch refuses any

        assertThat(index().byAttribute("attr_1199", "yes")).containsExactly("1199");
    }
}
