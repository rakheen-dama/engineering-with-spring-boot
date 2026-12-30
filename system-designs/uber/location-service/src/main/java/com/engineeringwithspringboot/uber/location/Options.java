package com.engineeringwithspringboot.uber.location;

import com.engineeringwithspringboot.uber.location.postgres.GistBatchedStore;
import com.engineeringwithspringboot.uber.location.postgres.PostgresDatabase;
import com.engineeringwithspringboot.uber.location.postgres.TableStore;
import com.engineeringwithspringboot.uber.location.redis.RedisGeoStore;
import com.engineeringwithspringboot.uber.location.redis.RedisNodes;
import com.engineeringwithspringboot.uber.location.shard.ByDriver;
import com.engineeringwithspringboot.uber.location.shard.CellAndNeighbours;
import com.engineeringwithspringboot.uber.location.shard.HomeCell;
import com.engineeringwithspringboot.uber.location.shard.Regions;
import com.engineeringwithspringboot.uber.location.shard.Sharding;
import java.time.InstantSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The episodes' options, each chosen by one property (LocationProperties). */
@Configuration
class Options {

    @Bean
    LocationStore locationStore(LocationProperties properties, Regions regions, InstantSource clock) {
        return switch (properties.store()) {
            case TABLE -> new TableStore(new PostgresDatabase(properties.database(), "location-table"), clock,
                    properties);
            case GIST_BATCHED -> new GistBatchedStore(new PostgresDatabase(properties.database(), "location-gist"),
                    clock, properties);
            case REDIS_GEO -> {
                var nodes = new RedisNodes(properties.redis());
                yield new RedisGeoStore(nodes, sharding(properties, regions, nodes.count()), clock, properties);
            }
        };
    }

    private static Sharding sharding(LocationProperties properties, Regions regions, int shards) {
        return switch (properties.sharding()) {
            case BY_DRIVER -> new ByDriver(shards);
            case HOME_CELL -> new HomeCell(regions, shards);
            case CELL_AND_NEIGHBOURS -> new CellAndNeighbours(regions, shards);
        };
    }
}
