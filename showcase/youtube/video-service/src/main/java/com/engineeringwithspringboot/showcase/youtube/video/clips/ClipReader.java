package com.engineeringwithspringboot.showcase.youtube.video.clips;

import com.engineeringwithspringboot.showcase.youtube.video.people.Person;
import com.engineeringwithspringboot.showcase.youtube.video.redis.RedisGate;
import com.engineeringwithspringboot.showcase.youtube.video.support.ClipId;
import com.engineeringwithspringboot.showcase.youtube.video.support.Fact;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** One clip, for one person: from Redis, else from Postgres, and then kept in Redis. Without Redis, from Postgres. */
@Component
public class ClipReader {

    /** A clip, and where it came from. */
    public record Found(Clip clip, Fact fact) {
    }

    private final Clips clips;
    private final ClipCache cache;

    ClipReader(Clips clips, ClipCache cache) {
        this.clips = clips;
        this.cache = cache;
    }

    /** A ready clip for everybody, another for its maker only. */
    public Found shownTo(Person person, UUID id) {
        var found = find(id);
        var clip = found.clip();
        if (!clip.status().isShown() || !clip.isReady() && !clip.maker().equals(person.id())) {
            throw ClipId.notFound();
        }
        return found;
    }

    public Clip ready(UUID id) {
        var clip = find(id).clip();
        if (!clip.isReady()) {
            throw ClipId.notFound();
        }
        return clip;
    }

    /** How processing it went, as JSON; null while it isn't over. */
    String processing(Clip clip) {
        if (clip.processing() != null || !clip.status().isFinal()) {
            return clip.processing();
        }
        try {
            var kept = cache.processing(clip.id());
            if (kept.isPresent()) {
                return kept.get();
            }
        } catch (RedisGate.Away e) {
            // Postgres has it too
        }
        return clips.find(clip.id()).map(Clip::processing).orElse(null);
    }

    private Found find(UUID id) {
        boolean away = false;
        try {
            var kept = cache.get(id);
            if (kept.isPresent()) {
                return new Found(kept.get(), new Fact("details-from-cache",
                        "clip details from cache, version " + kept.get().version()));
            }
        } catch (RedisGate.Away e) {
            away = true;
        }
        var clip = clips.find(id).orElseThrow(ClipId::notFound);
        boolean keptNow = !away && cache.put(clip);
        return new Found(clip, new Fact("details-from-postgres", "clip details from Postgres"
                + (away ? ": Redis isn't answering" : (keptNow ? ", now cached" : "") + ", version " + clip.version())));
    }
}
