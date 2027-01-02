package com.engineeringwithspringboot.showcase.instagram.post.drafts;

import com.engineeringwithspringboot.showcase.instagram.post.stores.Tables;
import com.engineeringwithspringboot.showcase.instagram.post.support.MovedClock;
import com.engineeringwithspringboot.showcase.instagram.post.support.PostTest;
import com.engineeringwithspringboot.showcase.instagram.post.support.SlowStorage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/** With a clock that a test moves, tables that no other test uses, and a storage that it can hold up. */
@Import(MovedClock.InPlace.class)
@TestPropertySource(properties = "POST_ACCESS_KEY=postlater")
abstract class LaterTest extends PostTest {

    static final SlowStorage STORAGE = new SlowStorage();

    @DynamicPropertySource
    static void slowStorage(DynamicPropertyRegistry registry) {
        registry.add("post.storage.endpoint", STORAGE::url);           // what STORAGE_URL is for
    }

    @Autowired
    MovedClock clock;
    @Autowired
    DraftTable drafts;
    @Autowired
    Storage storage;
    @Autowired
    Tables tables;
    @Autowired
    Sweep sweep;
}
