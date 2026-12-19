package com.engineeringwithspringboot.newsfeed.feed.read;

import com.engineeringwithspringboot.newsfeed.feed.FeedProperties;
import com.engineeringwithspringboot.newsfeed.feed.neighbours.Follows;
import com.engineeringwithspringboot.newsfeed.feed.neighbours.Posts;
import com.engineeringwithspringboot.newsfeed.feed.store.FeedStore;
import com.engineeringwithspringboot.newsfeed.feed.store.Readers;
import java.time.InstantSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ReadConfig {

    @Bean
    FeedBuild feedBuild(FeedProperties properties, FeedStore store, Readers readers, Follows follows, Posts posts,
                        InstantSource clock) {
        var onRead = new OnReadFeed(follows, posts);
        return switch (properties.build()) {
            case ON_READ -> onRead;
            case PRECOMPUTED -> new PrecomputedFeed(store, readers, new CelebrityPosts(follows, posts, properties), onRead,
                    properties, clock);
        };
    }
}
