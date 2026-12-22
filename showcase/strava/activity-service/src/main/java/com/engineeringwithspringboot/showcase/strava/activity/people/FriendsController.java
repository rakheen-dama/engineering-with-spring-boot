package com.engineeringwithspringboot.showcase.strava.activity.people;

import com.engineeringwithspringboot.showcase.strava.activity.people.Friendships.Status;
import com.engineeringwithspringboot.showcase.strava.activity.web.Caller;
import com.engineeringwithspringboot.showcase.strava.activity.web.Problems;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/friends")
class FriendsController {

    record Friend(Athlete athlete, @Schema(allowableValues = {"friends", "asks-you", "asked"}) String status) {

        static Friend of(Friendships.Friend friend) {
            return new Friend(friend.athlete(), key(friend.status()));
        }

        private static String key(Status status) {
            return status.name().toLowerCase(Locale.ROOT).replace('_', '-');
        }
    }

    record Friends(List<Friend> items) {
    }

    private final Friendships friendships;

    FriendsController(Friendships friendships) {
        this.friendships = friendships;
    }

    @Operation(operationId = "friends", summary = "The caller's friends, whom they asked, and who asks them",
            description = "Friends first, then those who ask, then those asked; by name")
    @Problems(401)
    @GetMapping
    Friends friends(@Caller Athlete me) {
        return new Friends(friendships.of(me).stream().map(Friend::of).toList());
    }

    @Operation(operationId = "befriend", summary = "Say yes: ask somebody, or accept who asks",
            description = "May be repeated. 400 for oneself; 404 not-found if nobody has this id")
    @Problems({400, 404})
    @PutMapping("/{friendId}")
    Friend befriend(@Caller Athlete me, @PathVariable String friendId) {
        return Friend.of(friendships.befriend(me, friendId));
    }

    @Operation(operationId = "unfriend", summary = "Say no: withdraw a friendship or a request, or decline one",
            description = "May be repeated, also for somebody one has nothing to do with")
    @Problems(404)
    @DeleteMapping("/{friendId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unfriend(@Caller Athlete me, @PathVariable String friendId) {
        friendships.unfriend(me, friendId);
    }
}
