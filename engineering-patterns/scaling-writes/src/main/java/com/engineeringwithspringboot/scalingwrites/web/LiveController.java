package com.engineeringwithspringboot.scalingwrites.web;

import com.engineeringwithspringboot.scalingwrites.live.BroadcastNodes;
import com.engineeringwithspringboot.scalingwrites.live.LiveLikesStrategy;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Episode 9: likes on live-stream comments, and what a viewer's screen shows. */
@RestController
@RequestMapping("/live")
class LiveController {

    record CommentLikes(long commentId, long likes) {
    }

    record ViewerSees(long viewerId, int node, long commentId, long likes) {
    }

    private final Map<String, LiveLikesStrategy> strategies;
    private final BroadcastNodes broadcast;
    private final JdbcClient jdbc;

    LiveController(Map<String, LiveLikesStrategy> strategies, BroadcastNodes broadcast, JdbcClient jdbc) {
        this.strategies = strategies;
        this.broadcast = broadcast;
        this.jdbc = jdbc;
    }

    @PostMapping("/comments/{id}/likes")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void like(@PathVariable long id, @RequestParam String strategy) {
        Strategies.pick(strategies, strategy).like(id);
    }

    @GetMapping("/comments/{id}")
    CommentLikes comment(@PathVariable long id) {
        long likes = jdbc.sql("SELECT like_count FROM live_comment_likes WHERE comment_id = ?")
                .param(id).query(Long.class).optional().orElse(0L);
        return new CommentLikes(id, likes);
    }

    /** Joins (if needed) and shows what this viewer currently sees for one comment. */
    @GetMapping("/viewers/{viewerId}/comments/{commentId}")
    ViewerSees viewer(@PathVariable long viewerId, @PathVariable long commentId) {
        var viewer = broadcast.join(viewerId);
        return new ViewerSees(viewerId, broadcast.nodeOf(viewerId), commentId, viewer.likesOn(commentId));
    }
}
