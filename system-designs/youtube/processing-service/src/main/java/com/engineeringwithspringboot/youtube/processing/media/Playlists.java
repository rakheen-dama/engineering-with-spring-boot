package com.engineeringwithspringboot.youtube.processing.media;

import java.util.List;
import java.util.Locale;

/** HLS playlists (RFC 8216): one media playlist per rung, and the multivariant playlist that lists the rungs. */
public final class Playlists {

    /** A segment in a media playlist: its URI (relative to the playlist) and duration. */
    public record Entry(String uri, double durationSeconds) {
    }

    /** A rung in the multivariant playlist. BANDWIDTH is the peak segment bit rate, which RFC 8216 4.3.4.2 requires. */
    public record Variant(String uri, long bandwidth, long averageBandwidth, int width, int height, String codecs) {
    }

    private Playlists() {
    }

    /** A VOD media playlist. EXT-X-TARGETDURATION is the longest segment, rounded (4.3.3.1). */
    public static String media(List<Entry> entries) {
        long target = entries.stream().mapToLong(e -> Math.round(e.durationSeconds())).max().orElse(1);
        var out = new StringBuilder("""
                #EXTM3U
                #EXT-X-VERSION:3
                #EXT-X-TARGETDURATION:%d
                #EXT-X-MEDIA-SEQUENCE:0
                #EXT-X-PLAYLIST-TYPE:VOD
                """.formatted(Math.max(1, target)));
        for (var entry : entries) {
            out.append(String.format(Locale.ROOT, "#EXTINF:%.3f,%n%s%n", entry.durationSeconds(), entry.uri()));
        }
        return out.append("#EXT-X-ENDLIST\n").toString();
    }

    public static String multivariant(List<Variant> variants) {
        var out = new StringBuilder("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-INDEPENDENT-SEGMENTS\n");
        for (var v : variants) {
            out.append("#EXT-X-STREAM-INF:BANDWIDTH=%d,AVERAGE-BANDWIDTH=%d,RESOLUTION=%dx%d,CODECS=\"%s\"\n%s\n"
                    .formatted(v.bandwidth(), v.averageBandwidth(), v.width(), v.height(), v.codecs(), v.uri()));
        }
        return out.toString();
    }
}
