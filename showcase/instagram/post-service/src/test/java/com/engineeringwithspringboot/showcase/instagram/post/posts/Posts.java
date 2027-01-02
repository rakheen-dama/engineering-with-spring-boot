package com.engineeringwithspringboot.showcase.instagram.post.posts;

import com.engineeringwithspringboot.showcase.instagram.post.support.Api;
import com.engineeringwithspringboot.showcase.instagram.post.support.Contract;

/** What a photo's run reports, from the contract's example. */
final class Posts {

    private Posts() {
    }

    static Media photo() {
        return Api.JSON.treeToValue(Api.JSON.readTree(Contract.example("ready-photo")).required("media"), Media.class);
    }
}
