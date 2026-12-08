package com.engineeringwithspringboot.elasticsearch;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.mapping.Property;
import co.elastic.clients.elasticsearch._types.mapping.PropertyBase;
import co.elastic.clients.elasticsearch.indices.stats.IndexStats;
import co.elastic.clients.transport.rest5_client.low_level.Request;
import co.elastic.clients.transport.rest5_client.low_level.Rest5Client;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.Map;

/**
 * What Elasticsearch itself reports: {@code _stats}, {@code _mapping} and {@code _nodes/stats}.
 * Contracts assert on these numbers, never on timings.
 */
@Component
public class EsStats {

    private final ElasticsearchClient client;
    private final Rest5Client rest;
    private final JsonMapper json;

    public EsStats(ElasticsearchClient client, Rest5Client rest, JsonMapper json) {
        this.client = client;
        this.rest = rest;
        this.json = json;
    }

    /** Refreshes that made new documents visible to search ({@code refresh.external_total}). */
    public long externalRefreshes(String index) throws IOException {
        return primaries(index).refresh().externalTotal();
    }

    /** Index operations the shard performed ({@code indexing.index_total}); every update is one, too. */
    public long indexOperations(String index) throws IOException {
        return primaries(index).indexing().indexTotal();
    }

    /** Old versions that updates soft-deleted and merges have not yet purged ({@code docs.deleted}). */
    public long deletedDocs(String index) throws IOException {
        return primaries(index).docs().deleted();
    }

    /** Lucene segments across the index's primary shards ({@code segments.count}). */
    public long segments(String index) throws IOException {
        return primaries(index).segments().count();
    }

    /** Every field the mapping holds, counting objects and multi-fields, as {@code index.mapping.total_fields.limit} does. */
    public int mappedFields(String index) throws IOException {
        var mapping = client.indices().getMapping(g -> g.index(index)).get(index).mappings();
        return count(mapping.properties());
    }

    /** Point-in-time readers still open on the node ({@code indices.search.point_in_time_current}). */
    public long openPointsInTime() throws IOException {
        // Not in the typed client's SearchStats, so read the raw JSON of GET /_nodes/stats/indices/search.
        var response = rest.performRequest(new Request("GET", "/_nodes/stats/indices/search"));
        try (var body = response.getEntity().getContent()) {
            long open = 0;
            for (var node : json.readTree(body).path("nodes")) {
                open += node.path("indices").path("search").path("point_in_time_current").asLong();
            }
            return open;
        }
    }

    private IndexStats primaries(String index) throws IOException {
        return client.indices().stats(s -> s.index(index)).indices().get(index).primaries();
    }

    private static int count(Map<String, Property> properties) {
        int fields = 0;
        for (var property : properties.values()) {
            fields++;
            if (property._get() instanceof PropertyBase base) {
                fields += count(base.properties()) + count(base.fields());
            }
        }
        return fields;
    }
}
