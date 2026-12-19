package com.engineeringwithspringboot.showcase.youtube.processing.clip;

import com.engineeringwithspringboot.showcase.youtube.processing.media.Check;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Cut;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Cut.Chunk;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Cutter;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Playlists;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Playlists.Bits;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Source;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Transcoder;
import com.engineeringwithspringboot.showcase.youtube.processing.storage.Bucket;
import com.engineeringwithspringboot.showcase.youtube.processing.storage.Keys;
import com.engineeringwithspringboot.showcase.youtube.processing.storage.WorkFolder;
import com.engineeringwithspringboot.showcase.youtube.processing.storage.WorkFolder.Space;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Interrupted;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import org.springframework.stereotype.Component;

@Component
public class MediaWork implements MediaTasks {

    private static final String SOUND = "sound.mka";
    /** The sound's own playlist waits here: playlists are published after everything they name. */
    static final String SOUND_PLAYLIST = "sound.m3u8";

    private final Bucket bucket;
    private final WorkFolder folder;
    private final Check check;
    private final Cutter cutter;
    private final Transcoder transcoder;

    MediaWork(Bucket bucket, WorkFolder folder, Check check, Cutter cutter, Transcoder transcoder) {
        this.bucket = bucket;
        this.folder = folder;
        this.check = check;
        this.cutter = cutter;
        this.transcoder = transcoder;
    }

    @Override
    public Source check(String clipId) {
        return Attempt.of("check", attempt -> {
            try (var space = folder.open()) {
                return check.look(fetch(Keys.upload(clipId), space, "source", attempt));
            }
        });
    }

    @Override
    public Cut cut(String clipId, Source source) {
        return Attempt.of("cut", attempt -> {
            try (var space = folder.open()) {
                return cutter.cut(fetch(Keys.upload(clipId), space, "source", attempt), source, new Cutter.Taker() {

                    @Override
                    public void sound(Path file) {
                        bucket.upload(file, Keys.work(clipId, SOUND));
                    }

                    @Override
                    public void chunk(Chunk chunk, Path file) {
                        bucket.upload(file, Keys.chunk(clipId, chunk.index()));
                    }
                });
            }
        });
    }

    @Override
    public PieceDone transcode(PieceOrder order) {
        return Attempt.of(ProcessClipRun.pieceTask(order.quality().name(), order.piece().index()), attempt -> {
            try (var space = folder.open()) {
                var id = order.clipId();
                var piece = order.piece();
                var name = order.quality().name();
                var chunk = fetch(Keys.chunk(id, piece.chunk().index()), space, "chunk.mkv", attempt);
                attempt.begin();
                transcoder.piece(chunk, piece, order.quality(), order.rate(), order.zero(), order.rotation());
                var file = Playlists.piece(piece.index());
                long bytes = publish(space.file(file), Keys.media(id, name + "/" + file));
                // Every piece's init.mp4 is the same; the first one's is published.
                long init = piece.index() > 0 ? 0 : publish(space.file("init.mp4"), Keys.media(id, name + "/init.mp4"));
                return new PieceDone(true, attempt.tries(), attempt.lost(), bytes, bytes + init);
            } catch (Interrupted e) {
                if (attempt.calledOff()) {
                    return new PieceDone(false, attempt.tries(), attempt.lost(), 0, 0);      // how far it got isn't lost
                }
                throw e;
            }
        });
    }

    @Override
    public SoundDone sound(String clipId, Cut cut) {
        return Attempt.of("sound", attempt -> {
            try (var space = folder.open()) {
                transcoder.sound(fetch(Keys.work(clipId, SOUND), space, SOUND, attempt), cut);
                var playlist = Files.readString(space.file("index.m3u8"));
                var seconds = Playlists.lengths(playlist);
                var pieces = new ArrayList<Long>();
                for (int i = 0; i < seconds.size(); i++) {
                    var file = Playlists.piece(i);
                    pieces.add(publish(space.file(file), Keys.media(clipId, "sound/" + file)));
                }
                long init = publish(space.file("init.mp4"), Keys.media(clipId, "sound/init.mp4"));
                bucket.write(playlist, Keys.work(clipId, SOUND_PLAYLIST));
                return new SoundDone(Bits.of(pieces, seconds, cut.length().toDouble()),
                        init + playlist.length() + pieces.stream().mapToLong(Long::longValue).sum());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    @Override
    public long still(PieceOrder order) {
        return Attempt.of("still", attempt -> {
            try (var space = folder.open()) {
                var id = order.clipId();
                var chunk = fetch(Keys.chunk(id, order.piece().chunk().index()), space, "chunk.mkv", attempt);
                transcoder.still(chunk, order.piece(), order.quality(), order.rate(), order.zero(), order.rotation());
                return publish(space.file("still.jpg"), Keys.media(id, "still.jpg"));
            }
        });
    }

    private Path fetch(String key, Space space, String name, Attempt attempt) {
        var file = space.file(name);
        bucket.download(key, file);
        attempt.answered();
        return file;
    }

    private long publish(Path file, String key) {
        bucket.upload(file, key);
        try {
            return Files.size(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
