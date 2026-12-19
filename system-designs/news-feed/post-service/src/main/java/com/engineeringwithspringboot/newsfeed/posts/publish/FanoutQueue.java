package com.engineeringwithspringboot.newsfeed.posts.publish;

import com.engineeringwithspringboot.newsfeed.posts.Post;
import com.engineeringwithspringboot.newsfeed.posts.aws.Outbound;
import com.engineeringwithspringboot.newsfeed.posts.trace.TraceContexts;
import tools.jackson.databind.json.JsonMapper;

/** Puts a new post on the queue feed-service's workers read ({@code contracts/events/post-created.schema.json}). */
class FanoutQueue {

    private final Outbound queue;
    private final JsonMapper json;
    private final TraceContexts traces;

    FanoutQueue(Outbound queue, JsonMapper json, TraceContexts traces) {
        this.queue = queue;
        this.json = json;
        this.traces = traces;
    }

    void send(Post.Ref post) {
        queue.send(json.writeValueAsString(post), traces.current());
    }
}
