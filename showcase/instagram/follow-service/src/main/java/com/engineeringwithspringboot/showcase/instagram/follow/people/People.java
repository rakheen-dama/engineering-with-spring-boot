package com.engineeringwithspringboot.showcase.instagram.follow.people;

import com.engineeringwithspringboot.showcase.instagram.follow.FollowProperties;
import com.engineeringwithspringboot.showcase.instagram.follow.support.InvalidInput;
import com.engineeringwithspringboot.showcase.instagram.follow.support.Refused;
import com.engineeringwithspringboot.showcase.instagram.follow.support.Refused.Code;
import java.util.List;
import org.springframework.stereotype.Service;

/** What a person can do here: look at others, follow them, and stop. */
@Service
class People {

    private final Accounts accounts;
    private final Follows follows;
    private final int popularFrom;

    People(Accounts accounts, Follows follows, FollowProperties properties) {
        this.accounts = accounts;
        this.follows = follows;
        this.popularFrom = properties.popularFrom();
    }

    List<Person> listed(String me) {
        mustBeKnown(me);
        var followed = follows.followedBy(me);
        return accounts.listed().stream().map(account -> Person.of(account, followed.contains(account.id()))).toList();
    }

    Person person(String me, String id) {
        mustBeKnown(me);
        return seenBy(me, id);
    }

    Person follow(String me, String id) {
        mustBeTwo(me, id);
        mustBeKnown(me);
        follows.follow(me, id);
        popularIfDue(id);
        return seenBy(me, id);
    }

    Person unfollow(String me, String id) {
        mustBeTwo(me, id);
        mustBeKnown(me);
        follows.unfollow(me, id);
        return seenBy(me, id);
    }

    /** Also after a follow that was there already: the service may have died after writing that one and before this. */
    private void popularIfDue(String id) {
        var account = accounts.find(id).orElseThrow(() -> new Refused(Code.NOT_FOUND));
        if (account.followers() >= popularFrom && !account.popular()) {
            accounts.becomesPopular(id);
        }
    }

    private Person seenBy(String me, String id) {
        return Person.of(accounts.find(id).orElseThrow(() -> new Refused(Code.NOT_FOUND)), follows.follows(me, id));
    }

    private void mustBeKnown(String me) {
        if (accounts.find(me).isEmpty()) {
            throw new Refused(Code.PERSON_UNKNOWN);
        }
    }

    private static void mustBeTwo(String me, String id) {
        if (me.equals(id)) {
            throw new InvalidInput("personId", "must be somebody else");
        }
    }
}
