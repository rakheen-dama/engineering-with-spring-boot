package com.engineeringwithspringboot.elasticsearch.basics;

import static org.assertj.core.api.Assertions.assertThat;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.engineeringwithspringboot.elasticsearch.ElasticsearchIntegrationTest;
import com.engineeringwithspringboot.elasticsearch.Indices;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.util.List;

@ElasticsearchIntegrationTest
class BookCatalogTest {

    static final Book GATSBY = new Book("gatsby", "The Great Gatsby", "F. Scott Fitzgerald",
            "A novel about the American Dream", 10.99, LocalDate.of(1925, 4, 10), List.of("classic", "fiction"));
    static final Book EXPECTATIONS = new Book("expectations", "Great Expectations", "Charles Dickens",
            "An orphan's coming of age", 16.50, LocalDate.of(1861, 8, 1), List.of("classic"));
    static final Book MOCKINGBIRD = new Book("mockingbird", "To Kill a Mockingbird", "Harper Lee",
            "Racial injustice in the American South", 12.99, LocalDate.of(1960, 7, 11), List.of("classic", "fiction"));

    @Autowired BookCatalog catalog;
    @Autowired Indices indices;
    @Autowired ElasticsearchClient client;

    @BeforeEach
    void freshIndex() throws Exception {
        catalog.createIndex();
    }

    @Test
    void everyWriteReportsItsSequenceNumberTermAndVersion() throws Exception {
        var written = List.of(catalog.add(GATSBY), catalog.add(EXPECTATIONS), catalog.add(MOCKINGBIRD));

        assertThat(written).extracting(Written::seqNo).as("the primary shard numbers operations in order")
                .containsExactly(0L, 1L, 2L);
        assertThat(written).extracting(Written::primaryTerm).as("first primary since the index was created")
                .containsOnly(1L);
        assertThat(written).extracting(Written::version).containsOnly(1L);
        assertThat(written).extracting(Written::shardsTotal).as("one shard, no replicas on a single node")
                .containsOnly(1);

        var updated = catalog.add(new Book("gatsby", GATSBY.title(), GATSBY.author(), GATSBY.description(),
                11.99, GATSBY.publishDate(), GATSBY.categories()));
        assertThat(updated.version()).as("re-indexing the same id is a new version").isEqualTo(2L);
        assertThat(updated.seqNo()).isEqualTo(3L);
    }

    @Test
    void getByIdReturnsTheDocumentStraightAway() throws Exception {
        catalog.add(GATSBY);

        assertThat(catalog.get("gatsby")).contains(GATSBY);
        assertThat(catalog.get("missing")).isEmpty();
    }

    @Test
    void searchMatchesTitleWordsAndFiltersByPrice() throws Exception {
        catalog.add(GATSBY);
        catalog.add(EXPECTATIONS);
        catalog.add(MOCKINGBIRD);
        indices.refresh(BookCatalog.INDEX); // search only sees refreshed segments - episode 4

        assertThat(catalog.search("great", 100)).extracting(Book::id)
                .containsExactlyInAnyOrder("gatsby", "expectations");
        assertThat(catalog.search("great", 15)).extracting(Book::id).containsExactly("gatsby");
    }

    @Test
    void theMappingIsWhatWeDeclared() throws Exception {
        var properties = client.indices().getMapping(g -> g.index(BookCatalog.INDEX))
                .get(BookCatalog.INDEX).mappings().properties();

        assertThat(properties.get("title").isText()).isTrue();
        assertThat(properties.get("author").isKeyword()).isTrue();
        assertThat(properties.get("price").isFloat()).isTrue();
        assertThat(properties.get("publishDate").isDate()).isTrue();
    }
}
