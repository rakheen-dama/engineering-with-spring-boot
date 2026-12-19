package com.engineeringwithspringboot.showcase.youtube.processing.media;

import static com.engineeringwithspringboot.showcase.youtube.processing.media.Cutter.with;

import com.engineeringwithspringboot.showcase.youtube.processing.media.Cut.Piece;
import com.engineeringwithspringboot.showcase.youtube.processing.support.OurFault;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Makes what is published from what was cut (docs-media.md, steps 5 to 7). Everything is made again from the same file with
 * the same numbers, so doing a step twice gives the same bytes.
 */
@Component
public class Transcoder {

    private static final long PIECE_BYTES = 20 * Limits.MB;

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
                "-g", gop, "-keyint_min", gop, "-sc_threshold", "0",
                "-output_ts_offset", "10", "-f", "hls", "-hls_segment_type", "fmp4", "-hls_time", "1000",
                "-hls_playlist_type", "vod", "-start_number", piece.index(), "-hls_fmp4_init_filename", "init.mp4",
                "-hls_segment_filename", folder.resolve("%05d.m4s"),
                "-hls_segment_options", "movflags=+negative_cts_offsets+frag_discont", folder.resolve("piece.m3u8")));
        Whole.mp4(folder.resolve(Playlists.piece(piece.index())));
        Whole.mp4(folder.resolve("init.mp4"));
    }

    /**
     * The whole clip's sound, in as many pieces as the picture, exactly as long: silence where the source has none. Writes
     * {@code index.m3u8} and what it lists next to the file.
     */
    public void sound(Path file, Cut cut) {
        long seconds = (long) Math.ceil(cut.length().toDouble());
        var limits = new Limits(Duration.ofSeconds(30 + seconds), Duration.ofSeconds(60 + seconds / 10), PIECE_BYTES);
        var folder = file.getParent();
        run("sound", limits, with(Tools.open(), "-copyts", "-i", file, "-map", "0:a:0",
                "-af", "asetpts=PTS-" + cut.zero().seconds() + "/TB,aresample=48000:async=1:min_hard_comp=0.02:first_pts=0,"
                        + "apad,atrim=end=" + cut.length().seconds(),
                "-c:a", "aac", "-b:a", "128k", "-ar", "48000", "-ac", "2", "-threads", "1",
                "-output_ts_offset", "10", "-f", "hls", "-hls_segment_type", "fmp4",
                "-hls_time", cut.length().plus(Ratio.of(1, 10)).by(Ratio.of(cut.count())).seconds(),
                "-hls_playlist_type", "vod", "-hls_fmp4_init_filename", "init.mp4",
                "-hls_segment_filename", folder.resolve("%05d.m4s"),
                "-hls_segment_options", "movflags=+frag_discont", folder.resolve("index.m3u8")));
        Whole.playlist(folder.resolve("index.m3u8"));
        Whole.mp4(folder.resolve("init.mp4"));
        for (int i = 0; i < pieces(folder); i++) {
            Whole.mp4(folder.resolve(Playlists.piece(i)));
        }
    }

    private static int pieces(Path folder) {
        try {
            return Playlists.lengths(Files.readString(folder.resolve("index.m3u8"))).size();
        } catch (IOException e) {
            throw new OurFault("a file wasn't written to its end");
        }
    }

    /** One picture, the first of {@code piece}, as {@code still.jpg} next to the chunk. */
    public void still(Path chunk, Piece piece, Quality quality, Ratio rate, Ratio zero, int rotation) {
        run("still", limits(piece, rate), with(Tools.open(),
                "-copyts", "-seek_timestamp", "1", "-noaccurate_seek", "-ss", piece.chunk().seek().seconds(), "-i", chunk,
                "-map", "0:v:0",
                "-vf", pictures(piece, rate, zero, "", rotation) + "scale=" + quality.width() + ":" + quality.height()
                        + ":flags=bicubic:out_range=full,setsar=1,format=yuvj420p",
                "-frames:v", "1", "-q:v", "4", "-f", "mjpeg", chunk.resolveSibling("still.jpg")));
    }

    /** Exactly the pictures of the clip's timeline from the piece's first one on, the right way up. */
    private static String pictures(Piece piece, Ratio rate, Ratio zero, String round, int rotation) {
        var turn = switch (rotation) {
            case 90 -> "transpose=2,";
            case 180 -> "hflip,vflip,";
            case 270 -> "transpose=1,";
            default -> "";
        };
        // After the source's last picture there is nothing to begin with: the clock is moved, so that one is shown from here on.
        var begin = piece.held() == null ? zero : zero.minus(Ratio.of(piece.first() - piece.held()).by(rate));
        return "setpts=PTS-" + begin.seconds() + "/TB,fps=fps=" + rate + ":start_time="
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
