package com.engineeringwithspringboot.newsfeed.feed.fanout;

/** Where {@link Fanout} puts the chunks of a large job. */
interface ChunkQueue {

    void send(Fanout.Chunk chunk);
}
