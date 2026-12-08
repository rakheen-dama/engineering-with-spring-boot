package com.engineeringwithspringboot.elasticsearch.hotfields;

import static org.assertj.core.api.Assertions.assertThat;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.engineeringwithspringboot.elasticsearch.ElasticsearchIntegrationTest;
import com.engineeringwithspringboot.elasticsearch.EsStats;
import com.engineeringwithspringboot.elasticsearch.Race;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Map;

@ElasticsearchIntegrationTest
public abstract class LikeCounterContractTest {

    static final int BOOKS = 5;
    static final int LIKES = 500;

    @Autowired Map<String, LikeCounter> strategies;
    @Autowired ElasticsearchClient client;
    @Autowired EsStats stats;

    protected abstract String strategy();

    LikeCounter counter() {
        return strategies.get(strategy());
    }

    @BeforeEach
    void books() throws Exception {
        counter().createIndex();
        for (int b = 0; b < BOOKS; b++) counter().add(new PopularBook("book-" + b, "Book " + b, 0));
    }

    @Test
    void aStormOfLikesIsCountedWithoutReindexingPerLike() throws Exception {
        long before = stats.indexOperations(LikeCounter.INDEX);

        Race.run(LIKES, fan -> counter().like("book-" + fan % BOOKS));
        counter().flush();

        for (int b = 0; b < BOOKS; b++) {
            var id = "book-" + b;
            assertThat(client.get(g -> g.index(LikeCounter.INDEX).id(id), PopularBook.class).source().likes())
                    .as("likes on %s", id).isEqualTo(LIKES / BOOKS);
        }
        long reindexes = stats.indexOperations(LikeCounter.INDEX) - before;
        assertThat(reindexes)
                .as("indexing.index_total for %d likes on %d books (docs.deleted now %d)",
                        LIKES, BOOKS, stats.deletedDocs(LikeCounter.INDEX))
                .isLessThanOrEqualTo(LIKES / 20);
    }
}
