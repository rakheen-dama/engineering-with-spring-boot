package com.engineeringwithspringboot.showcase.instagram.processing.draft;

import com.engineeringwithspringboot.showcase.instagram.processing.media.Cut;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Playlists;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Playlists.Bits;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Ratio;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Reason;
import com.engineeringwithspringboot.showcase.instagram.processing.storage.Bucket;
import com.engineeringwithspringboot.showcase.instagram.processing.storage.Keys;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class StepWork implements StepTasks {

    private final PostService postService;
    private final Bucket bucket;

    StepWork(PostService postService, Bucket bucket) {
        this.postService = postService;
        this.bucket = bucket;
    }

    @Override
    public Start ask(String draftId) {
        return Attempt.of("ask", attempt -> postService.mayIStart(draftId, attempt.run()));
    }

    @Override
    public List<Long> playlists(String draftId, Cut cut, List<Rendition> renditions, Bits sound) {
        return Attempt.of("playlists", attempt -> {
            var seconds = cut.pieces().stream().map(p -> Ratio.of(p.frames()).by(cut.rate()).toDouble()).toList();
            var bits = new ArrayList<Bits>();
            for (var rendition : renditions) {
                bits.add(Bits.of(rendition.pieceBytes(), seconds, cut.length().toDouble()).plus(sound == null ? Bits.NONE : sound));
                bucket.write(Playlists.quality(cut), Keys.media(draftId, rendition.quality().name() + "/index.m3u8"));
                attempt.answered();
            }
            if (sound != null) {
                bucket.write(new String(bucket.read(Keys.work(draftId, VideoWork.SOUND_PLAYLIST)), StandardCharsets.UTF_8),
                        Keys.media(draftId, "sound/index.m3u8"));
            }
            var qualities = renditions.stream().map(Rendition::quality).toList();
            bucket.write(Playlists.master(qualities, bits, cut.rate(), sound != null), Keys.media(draftId, "master.m3u8"));
            return bits.stream().map(Bits::bandwidth).toList();
        });
    }

    @Override
    public Told ready(String draftId, Media media) {
        return Attempt.of("ready", attempt -> postService.ready(draftId, media));
    }

    @Override
    public Told refused(String draftId, boolean photo, Reason reason) {
        return Attempt.of("refused", attempt -> postService.refused(draftId, photo, reason));
    }

    @Override
    public void removeWork(String draftId) {
        remove("removeWork", () -> bucket.deleteAll(Keys.work(draftId, "")));
    }

    @Override
    public void removeMade(String draftId) {
        remove("removeMade", () -> {
            bucket.deleteAll(Keys.media(draftId, ""));
            bucket.deleteAll(Keys.work(draftId, ""));
        });
    }

    @Override
    public void removeUpload(String draftId) {
        remove("removeUpload", () -> bucket.delete(Keys.upload(draftId)));
    }

    private static void remove(String task, Runnable work) {
        Attempt.of(task, attempt -> {
            work.run();
            return null;
        });
    }
}
