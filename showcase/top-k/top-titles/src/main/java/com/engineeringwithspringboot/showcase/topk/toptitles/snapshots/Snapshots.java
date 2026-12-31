package com.engineeringwithspringboot.showcase.topk.toptitles.snapshots;

import com.engineeringwithspringboot.showcase.topk.toptitles.redis.Redis;
import com.engineeringwithspringboot.showcase.topk.toptitles.redis.Script;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Deadline;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/** The newest snapshots, which all instances share (contracts/redis.md). Everything here throws {@link Redis.Away}. */
@Component
public class Snapshots {

    private static final String PREFIX = "top:";
    private static final String FULL = PREFIX + "full";
    private static final Script KEEP = Script.named("keep");
    private static final Script DROP = Script.named("drop");
    private static final Script BEGIN = Script.named("begin");
    private static final Script FINISH = Script.named("finish");

    private final Redis redis;

    Snapshots(Redis redis) {
        this.redis = redis;
    }

    /** Unless Redis has one that is as new. */
    boolean keep(String key, long revision, String json) {
        return redis.run(KEEP, List.of(PREFIX + key), Long.toString(revision), json);
    }

    /** Unless Redis has a newer one. */
    boolean drop(String key, long revision) {
        return redis.run(DROP, List.of(PREFIX + key), Long.toString(revision));
    }

    void begin(String fill) {
        redis.run(BEGIN, List.of(fillKey(fill)));
    }

    /** False: Redis has lost its memory since the fill began, or the fill took too long. */
    boolean finish(String fill) {
        return redis.run(FINISH, List.of(fillKey(fill), FULL));
    }

    /** Everything that the topic held has been written here, and nothing was lost since. */
    boolean full() {
        return redis.<Long>ask(commands -> commands.exists(FULL)) == 1;
    }

    /** The JSON of each, asked for together; null where there is none. */
    public List<String> read(Deadline deadline, String... keys) {
        return redis.fields(Stream.of(keys).map(PREFIX::concat).toList(), "json", deadline.left());
    }

    private static String fillKey(String fill) {
        return PREFIX + "fill:" + fill;
    }
}
