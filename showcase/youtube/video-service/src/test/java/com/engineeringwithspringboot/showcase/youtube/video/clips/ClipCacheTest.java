package com.engineeringwithspringboot.showcase.youtube.video.clips;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.youtube.video.support.TestClips;
import com.engineeringwithspringboot.showcase.youtube.video.support.Together;
import com.engineeringwithspringboot.showcase.youtube.video.support.WholeTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Clips in Redis: what a reader is shown is never older than what somebody was shown before. */
class ClipCacheTest extends WholeTest {

    @Autowired
    Clips table;
    @Autowired
    ClipCache cache;

    /** The lesson's known race: a reader brought "processing" from Postgres, was slow, and put it back over "ready". */
    @Test
    void aSlowReadersCopyNeverReplacesANewerOne() {
        var clip = clips.in("uploaded", "mara");
        api.start(clip);
        var read = table.find(clip).orElseThrow();                       // this reader stops here for a moment

        api.published(clip, TestClips.published(90));
        assertThat(cache.put(read)).isFalse();                           // and goes on

        assertThat(api.clip("ines", clip).status()).isEqualTo(200);
        assertThat(api.clip("mara", clip).text("status")).isEqualTo("ready");
        assertThat(redis().commands().hget("clip:" + clip, "version")).isEqualTo("7");
    }

    /** The same with many readers at once, each in its own time. */
    @Test
    void readersWhileAClipChanges() {
        for (int round = 0; round < 25; round++) {
            var clip = clips.in("uploaded", "mara");
            Together.run(16, i -> switch (i) {
                case 0 -> {
                    api.start(clip);
                    yield api.published(clip, TestClips.published(90));
                }
                default -> {
                    if (i % 4 == 0) {
                        redis().commands().del("clip:" + clip);          // so that readers have something to bring
                    }
                    yield api.clip("mara", clip);
                }
            });
            assertThat(api.clip("mara", clip).text("status")).as("round %d", round).isEqualTo("ready");
            assertThat(api.clip("ines", clip).status()).isEqualTo(200);
        }
    }

    @Test
    void theFactsSayWhereItCameFrom() {
        var clip = clips.ready("mara");
        assertThat(api.clip("ines", clip).fact("details-from-cache")).isEqualTo("clip details from cache, version 7");
        redis().commands().del("clip:" + clip);
        assertThat(api.clip("ines", clip).fact("details-from-postgres"))
                .isEqualTo("clip details from Postgres, now cached, version 7");
        assertThat(api.clip("ines", clip).facts()).containsExactly("details-from-cache");
        assertThat(api.clip("mara", clip).body().at("/processing/steps")).as("kept apart, and back with it").hasSize(5);
        assertThat(redis().commands().ttl("clip:" + clip)).isBetween(1L, 600L);
    }

    /** Parts that are reported don't change a clip's version, so a copy of it would be wrong at once. */
    @Test
    void anUnfinishedClipIsntKept() {
        var clip = clips.in("unfinished", "mara");
        assertThat(api.clip("mara", clip).fact("details-from-postgres")).isEqualTo("clip details from Postgres, version 5");
        assertThat(redis().commands().exists("clip:" + clip)).isZero();
        jdbc.sql("INSERT INTO upload_parts (clip_id, part, etag, bytes) VALUES (?, 1, 'x', 5)").param(clip).update();
        assertThat(api.clip("mara", clip).body().at("/upload/stored").asInt()).isEqualTo(1);
        assertThat(api.clip("mara", clip).body().at("/upload/parts").asInt()).isEqualTo(3);
    }

    @Test
    void aCopyThatCantBeReadCountsAsNone() {
        var clip = clips.ready("mara");
        redis().commands().hset("clip:" + clip, "clip", "{\"another\":\"format\"");
        assertThat(api.clip("ines", clip).facts()).containsExactly("details-from-postgres");
        assertThat(api.clip("ines", clip).facts()).containsExactly("details-from-cache");
    }
}
