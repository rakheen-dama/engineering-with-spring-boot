package com.engineeringwithspringboot.showcase.instagram.processing.media;

import static com.engineeringwithspringboot.showcase.instagram.processing.media.Cutter.with;

import com.engineeringwithspringboot.showcase.instagram.processing.media.Cut.Piece;
import com.engineeringwithspringboot.showcase.instagram.processing.support.OurFault;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Makes what is published from what was cut (youtube/docs-media.md, steps 5 to 7). Everything is made again from the same file with
 * the same numbers, so doing a step twice gives the same bytes.
 */
@Component
public class Transcoder {

    private static final Logger log = LoggerFactory.getLogger(Transcoder.class);

    /** x264 would write its version and settings into each piece, in a note beside the pictures (SEI, type 6), and ffmpeg its name into the header. */
    private static final List<String> UNSIGNED_PICTURES = List.of("-flags:v", "+bitexact", "-bsf:v", "filter_units=remove_types=6",
            "-metadata:s:v", "encoder=H.264");

    private static final long PIECE_BYTES = 20 * Limits.MB;
    /** As for a piece: it may have as far to go to its picture. */
    private static final Limits STILLS = Tools.limits(Duration.ofSeconds(60), PIECE_BYTES);

    private final Tools tools;

    Transcoder(Tools tools) {
        this.tools = tools;
    }

    /** One piece in one quality. Writes {@code init.mp4} and {@code 00007.m4s} next to the chunk. */
    public void piece(Path chunk, Piece piece, Quality quality, Ratio rate, Ratio zero, int rotation) {
        long gop = Cut.gop(rate);
        var folder = chunk.getParent();
        run("piece-" + quality.name(), limits(piece, rate), with(Tools.open(),
                "-copyts", "-seek_timestamp", "1", "-noaccurate_seek", "-ss", piece.chunk().seek().seconds(), "-i", chunk,
                "-map", "0:v:0",
                "-vf", pictures(piece, rate, zero, ":round=near", rotation) + "scale=" + quality.width() + ":" + quality.height()
                        + ":flags=bicubic,setsar=1,format=yuv420p,tpad=stop_mode=clone:stop=-1",
                "-frames:v", piece.frames(), "-fps_mode", "passthrough",
                "-c:v", "libx264", "-preset", "veryfast", "-profile:v", "main", "-level:v", "3.1", "-threads", "1",
                "-crf", "23", "-maxrate", quality.kilobits() + "k", "-bufsize", quality.kilobits() + "k",
                "-a53cc", "0", "-g", gop, "-keyint_min", gop, "-sc_threshold", "0",
                UNSIGNED_PICTURES, "-output_ts_offset", "10", "-f", "hls", "-hls_segment_type", "fmp4", "-hls_time", "1000",
                "-hls_playlist_type", "vod", "-start_number", piece.index(), "-hls_fmp4_init_filename", "init.mp4",
                "-hls_segment_filename", folder.resolve("%05d.m4s"),
                "-hls_segment_options", "movflags=+negative_cts_offsets+frag_discont", folder.resolve("piece.m3u8")));
        Whole.mp4(folder.resolve("init.mp4"));
        InitFile.removeSignature(folder.resolve("init.mp4"));
        long made = Whole.mp4(folder.resolve(Playlists.piece(piece.index())));
        if (made != piece.frames()) {
            throw lacking("piece " + piece.index() + " has " + made + " pictures instead of " + piece.frames());
        }
    }

    /**
     * The whole video's sound, in as many pieces as the picture, exactly as long: silence where the source has none. Writes
     * {@code index.m3u8} and what it lists next to the file.
     */
    public void sound(Path file, Cut cut) {
        long seconds = (long) Math.ceil(cut.length().toDouble());
        var limits = new Limits(Duration.ofSeconds(30 + seconds), Duration.ofSeconds(60 + seconds / 10), PIECE_BYTES);
        var folder = file.getParent();
        run("sound", limits, with(Tools.open(), "-copyts", "-i", file, "-map", "0:a:0",
                "-af", "asetpts=PTS-" + cut.zero().seconds() + "/TB,aresample=48000:async=1:min_hard_comp=0.02:first_pts=0,"
                        + "apad,atrim=end=" + cut.length().seconds(),
                "-c:a", "aac", "-b:a", "128k", "-ar", "48000", "-ac", "2", "-threads", "1", "-flags:a", "+bitexact",
                "-output_ts_offset", "10", "-f", "hls", "-hls_segment_type", "fmp4",
                "-hls_time", cut.length().plus(Ratio.of(1, 10)).by(Ratio.of(cut.count())).seconds(),
                "-hls_playlist_type", "vod", "-hls_fmp4_init_filename", "init.mp4",
                "-hls_segment_filename", folder.resolve("%05d.m4s"),
                "-hls_segment_options", "movflags=+frag_discont", folder.resolve("index.m3u8")));
        Whole.playlist(folder.resolve("index.m3u8"));
        Whole.mp4(folder.resolve("init.mp4"));
        InitFile.removeSignature(folder.resolve("init.mp4"));
        for (int i = 0; i < pieces(folder); i++) {
            if (Whole.mp4(folder.resolve(Playlists.piece(i))) == 0) {
                throw lacking("piece " + i + " of the sound is empty");
            }
        }
    }

    /** ffmpeg was content, but what it could read in the file wasn't enough. */
    private static Unusable lacking(String what) {
        log.warn("ffmpeg ended with 0, but {}", what);
        return new Unusable(Reason.DAMAGED);
    }

    private static int pieces(Path folder) {
        try {
            return Playlists.lengths(Files.readString(folder.resolve("index.m3u8"))).size();
        } catch (IOException e) {
            throw new OurFault("a file wasn't written to its end");
        }
    }

    /** One picture, in all the sizes a photo of that size has, next to the chunk. */
    public PictureFiles stills(Path chunk, Piece picture, Source source, Ratio zero) {
        var sizes = Size.of(source.width(), source.height());
        var arguments = with(Tools.open(), "-copyts", "-seek_timestamp", "1", "-noaccurate_seek",
                "-ss", picture.chunk().seek().seconds(), "-i", chunk);
        arguments.addAll(PictureFiles.arguments(pictures(picture, source.rate(), zero, "", source.rotation())
                + "scale=" + sizes.getLast() + ":flags=bicubic", sizes, chunk.getParent()));
        run("stills", STILLS, arguments);
        return PictureFiles.in(chunk.getParent(), sizes);
    }

    /** Exactly the pictures of the video's timeline from the piece's first one on, the right way up. */
    private static String pictures(Piece piece, Ratio rate, Ratio zero, String round, int rotation) {
        var turn = switch (rotation) {
            case 90 -> "transpose=2,";
            case 180 -> "hflip,vflip,";
            case 270 -> "transpose=1,";
            default -> "";
        };
        // After the source's last picture there is nothing to begin with: the clock is moved, so that one is shown from here on.
        var begin = piece.held() == null ? zero : zero.minus(Ratio.of(piece.first() - piece.held()).by(rate));
        // fps shows a picture until the next one or its own end, whichever of the video's pictures those are nearest to: at 60 a
        // second the last one can begin and end at the same. So the last one is first shown for a second more; before
        // setpts, after which ffmpeg 7.1 no longer knows the source's rate, and tpad adds nothing.
        return "tpad=stop_mode=clone:stop_duration=1,setpts=PTS-" + begin.seconds() + "/TB,fps=fps=" + rate + ":start_time="
                + Ratio.of(piece.first()).by(rate).seconds() + round + "," + turn;
    }

    private static Limits limits(Piece piece, Ratio rate) {
        long length = Math.round(10_000 * Ratio.of(piece.frames()).by(rate).toDouble());
        return Tools.limits(Duration.ofSeconds(20).plusMillis(length), PIECE_BYTES);
    }

    private void run(String what, Limits limits, List<String> arguments) {
        try {
            tools.ffmpeg(what, limits, arguments);
        } catch (Tools.Failed e) {
            throw e.as(Reason.DAMAGED);
        }
    }
}
