package com.engineeringwithspringboot.showcase.instagram.processing.draft;

import com.engineeringwithspringboot.showcase.instagram.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Check;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Cut;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Cut.Chunk;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Cutter;
import com.engineeringwithspringboot.showcase.instagram.processing.media.PictureFiles;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Playlists;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Playlists.Bits;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Source;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Transcoder;
import com.engineeringwithspringboot.showcase.instagram.processing.storage.Bucket;
import com.engineeringwithspringboot.showcase.instagram.processing.storage.Keys;
import com.engineeringwithspringboot.showcase.instagram.processing.storage.WorkFolder;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import org.springframework.stereotype.Component;

@Component
public class VideoWork implements VideoTasks {

    private static final String SOUND = "sound.mka";
    /** The sound's own playlist waits here: playlists are published after everything they name. */
    static final String SOUND_PLAYLIST = "sound.m3u8";

    private final Bucket bucket;
    private final Transport transport;
    private final WorkFolder folder;
    private final Check check;
    private final Cutter cutter;
    private final Transcoder transcoder;
    private final long most;

    VideoWork(Bucket bucket, Transport transport, WorkFolder folder, Check check, Cutter cutter, Transcoder transcoder,
              ProcessingProperties properties) {
        this.bucket = bucket;
        this.transport = transport;
        this.folder = folder;
        this.check = check;
        this.cutter = cutter;
        this.transcoder = transcoder;
        this.most = properties.limits().video().toBytes();
    }

    @Override
    public Source check(String draftId) {
        return Attempt.of("check", attempt -> {
            try (var space = folder.open(attempt::noRoom)) {
                return check.look(transport.fetchUpload(draftId, space, most, attempt));
            }
        });
    }

    @Override
    public Cut cut(String draftId, Source source) {
        return Attempt.of("cut", attempt -> {
            try (var space = folder.open(attempt::noRoom)) {
                return cutter.cut(transport.fetchUpload(draftId, space, most, attempt), source, new Cutter.Taker() {

                    @Override
                    public void sound(Path file) {
                        bucket.upload(file, Keys.work(draftId, SOUND));
                    }

                    @Override
                    public void chunk(Chunk chunk, Path file) {
                        bucket.upload(file, Keys.chunk(draftId, chunk.index()));
                    }
                });
            }
        });
    }

    @Override
    public PieceDone transcode(PieceOrder order) {
        var name = order.quality().name();
        var piece = order.piece();
        return Attempt.of(PrepareMediaRun.pieceTask(name, piece.index()), attempt -> {
            try (var space = folder.open(attempt::noRoom)) {
                var id = order.draftId();
                var chunk = transport.fetch(Keys.chunk(id, piece.chunk().index()), space, "chunk.mkv", attempt);
                attempt.begin();
                transcoder.piece(chunk, piece, order.quality(), order.rate(), order.zero(), order.rotation());
                var file = Playlists.piece(piece.index());
                long bytes = publish(space.file(file), Keys.media(id, name + "/" + file));
                if (piece.index() == 0) {                          // every piece's is the same
                    publish(space.file("init.mp4"), Keys.media(id, name + "/init.mp4"));
                }
                return new PieceDone(attempt.tries(), attempt.lost(), bytes);
            }
        });
    }

    @Override
    public Bits sound(String draftId, Cut cut) {
        return Attempt.of("sound", attempt -> {
            try (var space = folder.open(attempt::noRoom)) {
                transcoder.sound(transport.fetch(Keys.work(draftId, SOUND), space, SOUND, attempt), cut);
                var playlist = Files.readString(space.file("index.m3u8"));
                var seconds = Playlists.lengths(playlist);
                var pieces = new ArrayList<Long>();
                for (int i = 0; i < seconds.size(); i++) {
                    var file = Playlists.piece(i);
                    pieces.add(publish(space.file(file), Keys.media(draftId, "sound/" + file)));
                }
                publish(space.file("init.mp4"), Keys.media(draftId, "sound/init.mp4"));
                bucket.write(playlist, Keys.work(draftId, SOUND_PLAYLIST));
                return Bits.of(pieces, seconds, cut.length().toDouble());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    @Override
    public PictureFiles stills(String draftId, Source source, Cut cut) {
        return Attempt.of("stills", attempt -> {
            try (var space = folder.open(attempt::noRoom)) {
                var picture = cut.picture(cut.frames() / 3);
                var chunk = transport.fetch(Keys.chunk(draftId, picture.chunk().index()), space, "chunk.mkv", attempt);
                return transport.publish(transcoder.stills(chunk, picture, source, cut.zero()), space, draftId);
            }
        });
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
