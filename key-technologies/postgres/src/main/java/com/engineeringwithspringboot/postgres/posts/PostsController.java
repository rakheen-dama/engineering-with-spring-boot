package com.engineeringwithspringboot.postgres.posts;

import static com.engineeringwithspringboot.postgres.web.Strategies.pick;

import com.engineeringwithspringboot.postgres.db.Explain;
import com.engineeringwithspringboot.postgres.db.Plan;
import com.engineeringwithspringboot.postgres.db.Query;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/** Each search has a twin under {@code /plan} that returns what EXPLAIN ANALYZE says about it. */
@RestController
@RequestMapping("/posts")
class PostsController {

    private final Map<String, PostSearch> search;
    private final Map<String, TaggedVideos> tagged;
    private final Map<String, NearbyPosts> nearby;
    private final Explain explain;

    PostsController(Map<String, PostSearch> search, Map<String, TaggedVideos> tagged, Map<String, NearbyPosts> nearby,
                    Explain explain) {
        this.search = search;
        this.tagged = tagged;
        this.nearby = nearby;
        this.explain = explain;
    }

    /** {@code curl 'localhost:8080/posts/search?q=running&strategy=tsvector-gin'} */
    @GetMapping("/search")
    List<Long> search(@RequestParam String q, @RequestParam String strategy) {
        return ids(pick(search, strategy).search(q));
    }

    @GetMapping("/search/plan")
    Plan searchPlan(@RequestParam String q, @RequestParam String strategy) {
        return explain.plan(pick(search, strategy).search(q));
    }

    /** {@code curl 'localhost:8080/posts/videos?hashtag=coding&strategy=jsonb-containment'} */
    @GetMapping("/videos")
    List<Long> videos(@RequestParam String hashtag, @RequestParam String strategy) {
        return ids(pick(tagged, strategy).videosTagged(hashtag));
    }

    @GetMapping("/videos/plan")
    Plan videosPlan(@RequestParam String hashtag, @RequestParam String strategy) {
        return explain.plan(pick(tagged, strategy).videosTagged(hashtag));
    }

    /** {@code curl 'localhost:8080/posts/nearby?lat=37.7749&lon=-122.4194&meters=5000&strategy=postgis-gist'} */
    @GetMapping("/nearby")
    List<Long> nearby(@RequestParam double lat, @RequestParam double lon, @RequestParam double meters,
                      @RequestParam String strategy) {
        return ids(pick(nearby, strategy).within(lat, lon, meters));
    }

    @GetMapping("/nearby/plan")
    Plan nearbyPlan(@RequestParam double lat, @RequestParam double lon, @RequestParam double meters,
                    @RequestParam String strategy) {
        return explain.plan(pick(nearby, strategy).within(lat, lon, meters));
    }

    private List<Long> ids(Query query) {
        return explain.statement(query).query(Long.class).list();
    }
}
