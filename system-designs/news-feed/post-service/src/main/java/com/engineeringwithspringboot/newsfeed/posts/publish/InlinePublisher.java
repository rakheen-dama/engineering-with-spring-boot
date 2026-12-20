package com.engineeringwithspringboot.newsfeed.posts.publish;

import com.engineeringwithspringboot.newsfeed.posts.Post;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Episode 4's ❌ option: feed-service writes the post into every follower's feed while the author waits. The more
 * followers, the longer; and without feed-service nobody can post.
 */
class InlinePublisher implements Publisher {

    private final RestClient feed;

    InlinePublisher(RestClient feed) {
        this.feed = feed;
    }

    @Override
    public void saved(Post post) {
        try {
            feed.post().uri("/internal/fanout").body(new Post.Ref(post.postId(), post.authorId()))
                    .retrieve().toBodilessEntity();
        } catch (RestClientException e) {
            throw new NotPublished(e);
        }
    }
}
