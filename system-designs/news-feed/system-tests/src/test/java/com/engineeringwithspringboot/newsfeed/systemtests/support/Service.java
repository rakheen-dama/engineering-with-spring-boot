package com.engineeringwithspringboot.newsfeed.systemtests.support;


import com.engineeringwithspringboot.newsfeed.feed.FeedApplication;
import com.engineeringwithspringboot.newsfeed.follows.FollowsApplication;
import com.engineeringwithspringboot.newsfeed.gateway.GatewayApplication;
import com.engineeringwithspringboot.newsfeed.posts.PostsApplication;

/** The design's services, in the order they start: feed-service makes the queues the others send to. */
public enum Service {

    FEED(FeedApplication.class, FeedApplication.CONFIG_NAME),
    POSTS(PostsApplication.class, PostsApplication.CONFIG_NAME),
    FOLLOWS(FollowsApplication.class, FollowsApplication.CONFIG_NAME),
    GATEWAY(GatewayApplication.class, GatewayApplication.CONFIG_NAME);

    final Class<?> main;
    final String configName;

    Service(Class<?> main, String configName) {
        this.main = main;
        this.configName = configName;
    }
}
