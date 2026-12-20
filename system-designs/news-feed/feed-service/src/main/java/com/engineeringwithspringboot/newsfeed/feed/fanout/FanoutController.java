package com.engineeringwithspringboot.newsfeed.feed.fanout;

import com.engineeringwithspringboot.newsfeed.feed.PostRef;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Fan-out as a call that answers when it is done: episode 4's ❌ option uses it, nothing else does. */
@RestController
class FanoutController {

    private final Fanout fanout;

    FanoutController(Fanout fanout) {
        this.fanout = fanout;
    }

    @PostMapping("/internal/fanout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void fanout(@RequestBody PostRef post) {
        fanout.newPost(post);
    }
}
