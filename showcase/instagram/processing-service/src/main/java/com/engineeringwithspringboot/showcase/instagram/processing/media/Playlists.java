package com.engineeringwithspringboot.showcase.instagram.processing.media;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The text files that tell a player what there is (youtube/docs-media.md, "Published files"). */
public final class Playlists {

    private static final String SOUND = "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"sound\",NAME=\"Sound\",DEFAULT=YES,"
            + "AUTOSELECT=YES,CHANNELS=\"2\",URI=\"sound/index.m3u8\"\n";

    /** Bits a second: at their most over any piece, and over the whole video. */
    public record Bits(double most, double average) {

        public static final Bits NONE = new Bits(0, 0);

        /** @param bytes of each piece; {@code seconds}: the length of each */
        public static Bits of(List<Long> bytes, List<Double> seconds, double length) {
            double most = 0;
            long all = 0;
            for (int i = 0; i < bytes.size(); i++) {
                most = Math.max(most, 8 * bytes.get(i) / seconds.get(i));
                all += bytes.get(i);
            }
            return new Bits(most, 8 * all / length);
        }

        public Bits plus(Bits other) {
            return new Bits(most + other.most, average + other.average);
        }

        /** What the playlist says, and the report. */
        public long bandwidth() {
            return (long) most + 1;
        }
    }

    private Playlists() {
    }

    /** One quality's pieces. */
    public static String quality(Cut cut) {
        var text = new StringBuilder();
        double longest = 0;
        for (var piece : cut.pieces()) {
            double seconds = Ratio.of(piece.frames()).by(cut.rate()).toDouble();
            longest = Math.max(longest, seconds);
            text.append(String.format(Locale.ROOT, "#EXTINF:%.6f,\n%s\n", seconds, piece(piece.index())));
        }
        return "#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-TARGETDURATION:" + Math.max(1, (int) (longest + 0.5))
                + "\n#EXT-X-MEDIA-SEQUENCE:0\n#EXT-X-PLAYLIST-TYPE:VOD\n#EXT-X-INDEPENDENT-SEGMENTS\n"
                + "#EXT-X-MAP:URI=\"init.mp4\"\n" + text + "#EXT-X-ENDLIST\n";
    }

    /** All qualities, the largest first, and the sound if there is one. {@code bits}: each quality's, sound included. */
    public static String master(List<Quality> qualities, List<Bits> bits, Ratio rate, boolean sound) {
        var text = new StringBuilder("#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-INDEPENDENT-SEGMENTS\n").append(sound ? SOUND : "");
        for (int i = 0; i < qualities.size(); i++) {
            var quality = qualities.get(i);
            text.append(String.format(Locale.ROOT, "#EXT-X-STREAM-INF:BANDWIDTH=%d,AVERAGE-BANDWIDTH=%d,RESOLUTION=%dx%d,"
                            + "FRAME-RATE=%.3f,CODECS=\"avc1.4d401f%s\"%s\n", bits.get(i).bandwidth(),
                    (long) bits.get(i).average() + 1, quality.width(), quality.height(), rate.toDouble(),
                    sound ? ",mp4a.40.2" : "", sound ? ",AUDIO=\"sound\"" : "")).append(quality.name()).append("/index.m3u8\n");
        }
        return text.toString();
    }

    /** A piece's file name. */
    public static String piece(int index) {
        return String.format(Locale.ROOT, "%05d.m4s", index);
    }

    /** The lengths in a playlist that ffmpeg wrote, in seconds. */
    public static List<Double> lengths(String playlist) {
        var all = new ArrayList<Double>();
        playlist.lines().filter(l -> l.startsWith("#EXTINF:"))
                .forEach(l -> all.add(Double.parseDouble(l.substring("#EXTINF:".length()).replace(",", ""))));
        return all;
    }
}
