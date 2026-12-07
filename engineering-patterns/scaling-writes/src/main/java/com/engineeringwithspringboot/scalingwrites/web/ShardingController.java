package com.engineeringwithspringboot.scalingwrites.web;

import com.engineeringwithspringboot.scalingwrites.ScalingWritesProperties;
import com.engineeringwithspringboot.scalingwrites.engagement.PostNotFoundException;
import com.engineeringwithspringboot.scalingwrites.sharding.PlacementStrategy;
import com.engineeringwithspringboot.scalingwrites.sharding.ReshardStrategy;
import com.engineeringwithspringboot.scalingwrites.sharding.ShardedPost;
import com.engineeringwithspringboot.scalingwrites.sharding.ShardedPosts;
import com.engineeringwithspringboot.scalingwrites.sharding.Topology;
import com.engineeringwithspringboot.scalingwrites.sharding.User;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Episode 6 ({@code ?placement=}) and episode 7 (routed through the slot map, {@code ?strategy=}). */
@RestController
@RequestMapping("/sharded")
class ShardingController {

    record NewPost(long userId, String country, String content) {
    }

    record Created(long id) {
    }

    record Layout(int shards, Map<Integer, Long> postsPerShard) {
    }

    private final Map<String, PlacementStrategy> placements;
    private final Map<String, ReshardStrategy> reshards;
    private final ShardedPosts posts;
    private final Topology topology;
    private final int shardCount;

    ShardingController(Map<String, PlacementStrategy> placements, Map<String, ReshardStrategy> reshards,
                       ShardedPosts posts, Topology topology, ScalingWritesProperties props) {
        this.placements = placements;
        this.reshards = reshards;
        this.posts = posts;
        this.topology = topology;
        this.shardCount = props.sharding().count();
    }

    // ── Episode 6 ───────────────────────────────────────────────────────

    @PostMapping("/posts")
    @ResponseStatus(HttpStatus.CREATED)
    Created create(@RequestBody NewPost post, @RequestParam String placement) {
        var author = new User(post.userId(), post.country());
        long id = posts.createAll(Strategies.pick(placements, placement), shardCount,
                List.of(new ShardedPosts.NewPost(author, post.content()))).getFirst();
        return new Created(id);
    }

    @GetMapping("/users/{userId}/posts")
    List<ShardedPost> byUser(@PathVariable long userId, @RequestParam String country, @RequestParam String placement) {
        return posts.postsByUser(Strategies.pick(placements, placement), shardCount, new User(userId, country));
    }

    @GetMapping("/layout")
    Layout layout() {
        return new Layout(topology.shards(), posts.rowsPerShard());
    }

    // ── Episode 7 ───────────────────────────────────────────────────────

    @PostMapping("/routed/posts")
    @ResponseStatus(HttpStatus.CREATED)
    Created createRouted(@RequestBody NewPost post) {
        return new Created(posts.create(new User(post.userId(), post.country()), post.content()));
    }

    @PostMapping("/routed/posts/{id}/likes")
    void likeRouted(@PathVariable long id) {
        if (!posts.like(id)) throw new PostNotFoundException(id);
    }

    @GetMapping("/routed/posts/{id}")
    ShardedPost findRouted(@PathVariable long id) {
        return posts.find(id).orElseThrow(() -> new PostNotFoundException(id));
    }

    @PostMapping("/reshard")
    Layout reshard(@RequestParam String strategy, @RequestParam int to) {
        Strategies.pick(reshards, strategy).reshard(to);
        return layout();
    }
}
