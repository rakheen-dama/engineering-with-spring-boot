package com.engineeringwithspringboot.showcase.instagram.follow.people;

import io.swagger.v3.oas.annotations.media.Schema;

/** An account as the caller sees it. */
@Schema(requiredProperties = {"id", "name", "followers", "following", "popular", "followedByMe"})
record Person(String id, String name, long followers, long following,
              @Schema(description = "their posts are fetched on reading, not copied") boolean popular,
              @Schema(description = "by the caller, this moment") boolean followedByMe) {

    static Person of(Account account, boolean followedByMe) {
        return new Person(account.id(), account.name(), account.followers(), account.following(), account.popular(), followedByMe);
    }
}
