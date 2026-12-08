package com.engineeringwithspringboot.elasticsearch.geo;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.Refresh;
import co.elastic.clients.elasticsearch.core.search.Hit;
import com.engineeringwithspringboot.elasticsearch.Indices;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * ✅ A {@code geo_point} field, indexed in a two-dimensional BKD tree, and a {@code geo_distance} query:
 * a real circle, answered in one pass over both dimensions.
 */
@Component("geo-point")
class GeoPointDistance implements NearbySearch {

    private final ElasticsearchClient client;
    private final Indices indices;

    GeoPointDistance(ElasticsearchClient client, Indices indices) {
        this.client = client;
        this.indices = indices;
    }

    @Override
    public void createIndex() throws IOException {
        indices.recreate(INDEX, """
                {
                  "settings": { "number_of_shards": 1, "number_of_replicas": 0 },
                  "mappings": { "properties": { "name": { "type": "text" }, "location": { "type": "geo_point" } } }
                }
                """);
    }

    @Override
    public void addAll(List<Restaurant> restaurants) throws IOException {
        var response = client.bulk(b -> {
            b.index(INDEX).refresh(Refresh.WaitFor);
            restaurants.forEach(r -> b.operations(op -> op.index(i -> i.id(r.id())
                    .document(Map.of("name", r.name(), "location", Map.of("lat", r.lat(), "lon", r.lon()))))));
            return b;
        });
        if (response.errors()) throw new IllegalStateException("bulk index failed: " + response.items());
    }

    @Override
    public List<String> within(double lat, double lon, double km) throws IOException {
        return client.search(s -> s.index(INDEX).query(q -> q.geoDistance(g -> g
                        .field("location")
                        .distance(km + "km")
                        .location(l -> l.latlon(ll -> ll.lat(lat).lon(lon))))),
                Map.class).hits().hits().stream().map(Hit::id).toList();
    }
}
