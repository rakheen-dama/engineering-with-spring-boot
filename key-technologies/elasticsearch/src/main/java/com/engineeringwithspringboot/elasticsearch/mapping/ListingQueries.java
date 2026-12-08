package com.engineeringwithspringboot.elasticsearch.mapping;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.Refresh;
import co.elastic.clients.elasticsearch.core.search.Hit;

import java.io.IOException;
import java.util.List;

/**
 * The reads and writes are identical for both strategies on purpose: only the mapping differs.
 * A {@code term} query looks for one exact token, the way a {@code keyword} field stores it.
 */
abstract class ListingQueries implements ListingIndex {

    protected final ElasticsearchClient client;

    ListingQueries(ElasticsearchClient client) {
        this.client = client;
    }

    @Override
    public void addAll(List<Listing> listings) throws IOException {
        var response = client.bulk(b -> {
            b.index(INDEX).refresh(Refresh.WaitFor); // visible to search when this returns (episode 4)
            listings.forEach(l -> b.operations(op -> op.index(i -> i.id(l.id()).document(l))));
            return b;
        });
        if (response.errors()) {
            var failed = response.items().stream().filter(item -> item.error() != null).toList();
            throw new RejectedListings(failed.size(), failed.getFirst().error().reason());
        }
    }

    @Override
    public List<String> byAuthor(String exactAuthor) throws IOException {
        return ids(client.search(s -> s.index(INDEX)
                .query(q -> q.term(t -> t.field("author").value(exactAuthor))), Listing.class).hits().hits());
    }

    @Override
    public List<String> byAttribute(String key, String value) throws IOException {
        return ids(client.search(s -> s.index(INDEX)
                .query(q -> q.term(t -> t.field("attributes." + key).value(value))), Listing.class).hits().hits());
    }

    private static List<String> ids(List<Hit<Listing>> hits) {
        return hits.stream().map(Hit::id).toList();
    }
}
