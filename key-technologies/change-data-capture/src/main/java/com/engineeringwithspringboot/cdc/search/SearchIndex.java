package com.engineeringwithspringboot.cdc.search;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Elasticsearch index housekeeping. Each strategy has its own index, so they never overwrite each other. */
@Component
public class SearchIndex {

    private final ElasticsearchClient client;

    SearchIndex(ElasticsearchClient client) {
        this.client = client;
    }

    public void createIfMissing(String index) {
        try {
            if (client.indices().exists(e -> e.index(index)).value()) return;
            client.indices().create(c -> c.index(index).mappings(m -> m
                    .properties("name", p -> p.text(t -> t))
                    .properties("price", p -> p.scaledFloat(s -> s.scalingFactor(100.0)))
                    .properties("version", p -> p.long_(l -> l))));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Drops the index and creates it empty: the search copy is derived, so we can throw it away. */
    public void recreate(String index) {
        try {
            client.indices().delete(d -> d.index(index).ignoreUnavailable(true));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        createIfMissing(index);
    }

    public void refresh(String index) {
        try {
            client.indices().refresh(r -> r.index(index));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The document and its {@code _version}, as Elasticsearch reports them. */
    public record Hit(ProductDoc doc, long esVersion) {
    }

    public Optional<Hit> get(String index, long id) {
        try {
            var response = client.get(g -> g.index(index).id(String.valueOf(id)), ProductDoc.class);
            return response.found() ? Optional.of(new Hit(response.source(), response.version())) : Optional.empty();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
