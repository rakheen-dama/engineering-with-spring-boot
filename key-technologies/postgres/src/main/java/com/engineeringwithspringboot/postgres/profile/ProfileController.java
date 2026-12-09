package com.engineeringwithspringboot.postgres.profile;

import static com.engineeringwithspringboot.postgres.web.Strategies.pick;

import com.engineeringwithspringboot.postgres.db.Explain;
import com.engineeringwithspringboot.postgres.db.Plan;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
class ProfileController {

    record Post(long id, String title, OffsetDateTime createdAt) {
    }

    private final Map<String, LatestPosts> latestPosts;
    private final Map<String, ActiveMember> members;
    private final Explain explain;

    ProfileController(Map<String, LatestPosts> latestPosts, Map<String, ActiveMember> members, Explain explain) {
        this.latestPosts = latestPosts;
        this.members = members;
        this.explain = explain;
    }

    /** {@code curl 'localhost:8080/profiles/42/posts?strategy=composite'} */
    @GetMapping("/profiles/{userId}/posts")
    List<Post> latest(@PathVariable long userId, @RequestParam String strategy) {
        return explain.statement(pick(latestPosts, strategy).latest(userId)).query(Post.class).list();
    }

    /** {@code curl 'localhost:8080/profiles/42/posts/plan?strategy=no-index'} */
    @GetMapping("/profiles/{userId}/posts/plan")
    Plan latestPlan(@PathVariable long userId, @RequestParam String strategy) {
        return explain.plan(pick(latestPosts, strategy).latest(userId));
    }

    /** {@code curl 'localhost:8080/members?email=member7@example.com&strategy=partial'} */
    @GetMapping("/members")
    List<Long> activeMember(@RequestParam String email, @RequestParam String strategy) {
        return explain.statement(pick(members, strategy).byEmail(email)).query(Long.class).list();
    }

    @GetMapping("/members/plan")
    Plan activeMemberPlan(@RequestParam String email, @RequestParam String strategy) {
        return explain.plan(pick(members, strategy).byEmail(email));
    }
}
