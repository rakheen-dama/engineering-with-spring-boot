package com.engineeringwithspringboot.elasticsearch;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.mapping.Property;
import co.elastic.clients.elasticsearch._types.mapping.PropertyBase;
import co.elastic.clients.elasticsearch.indices.stats.IndexStats;
import co.elastic.clients.elasticsearch.nodes.stats.NodeStatsMetric;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Map;

/**
 * What Elasticsearch itself reports: {@code _stats}, {@code _mapping} and {@code _nodes/stats}.
 * Contracts assert on these numbers, never on timings.
 */
@Component
public class EsStats {

    private final ElasticsearchClient client;

    public EsStats(ElasticsearchClient client) {
        this.client = client;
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

    /**
     * Search contexts still open on the node ({@code indices.search.open_contexts}): one per shard for every
     * open point in time (and scroll). A PIT that is never closed keeps its segments pinned until it expires.
     */
    public long openSearchContexts() throws IOException {
        long open = 0;
        for (var node : client.nodes().stats(s -> s.metric(NodeStatsMetric.Indices)).nodes().values()) {
            var contexts = node.indices().search().openContexts();
            if (contexts == null) throw new IllegalStateException("node stats did not report indices.search.open_contexts");
            open += contexts;
        }
        return open;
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
