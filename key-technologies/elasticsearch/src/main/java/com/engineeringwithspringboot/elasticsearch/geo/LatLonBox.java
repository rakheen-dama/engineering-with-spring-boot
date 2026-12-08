package com.engineeringwithspringboot.elasticsearch.geo;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.Refresh;
import co.elastic.clients.elasticsearch.core.search.Hit;
import com.engineeringwithspringboot.elasticsearch.Indices;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;

/**
 * ❌ Latitude and longitude as two plain numbers, filtered with two {@code range}s. That is a square,
 * not a circle: its corners are about 41% further away than the radius, so they match too.
 * (And each range is answered on its own, then intersected: a wide band of latitudes AND a wide band of longitudes.)
 */
@Component("lat-lon-box")
class LatLonBox implements NearbySearch {

    static final double KM_PER_DEGREE_LAT = 111.32;

    private final ElasticsearchClient client;
    private final Indices indices;

    LatLonBox(ElasticsearchClient client, Indices indices) {
        this.client = client;
        this.indices = indices;
    }

    @Override
    public void createIndex() throws IOException {
        indices.recreate(INDEX, """
                {
                  "settings": { "number_of_shards": 1, "number_of_replicas": 0 },
                  "mappings": { "properties": { "name": { "type": "text" }, "lat": { "type": "double" }, "lon": { "type": "double" } } }
                }
                """);
    }

    @Override
    public void addAll(List<Restaurant> restaurants) throws IOException {
        var response = client.bulk(b -> {
            b.index(INDEX).refresh(Refresh.WaitFor);
            restaurants.forEach(r -> b.operations(op -> op.index(i -> i.id(r.id()).document(r))));
            return b;
        });
        if (response.errors()) throw new IllegalStateException("bulk index failed: " + response.items());
    }

    @Override
    public List<String> within(double lat, double lon, double km) throws IOException {
        double dLat = km / KM_PER_DEGREE_LAT;
        double dLon = km / (KM_PER_DEGREE_LAT * Math.cos(Math.toRadians(lat)));
        return client.search(s -> s.index(INDEX).query(q -> q.bool(b -> b
                        .filter(f -> f.range(r -> r.number(n -> n.field("lat").gte(lat - dLat).lte(lat + dLat))))
                        .filter(f -> f.range(r -> r.number(n -> n.field("lon").gte(lon - dLon).lte(lon + dLon)))))),
                Restaurant.class).hits().hits().stream().map(Hit::id).toList();
    }
}
