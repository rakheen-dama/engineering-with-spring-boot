package com.engineeringwithspringboot.youtube.systemtests.support;

import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * A video player, modelled: what a player would download, second by second, over a network whose bandwidth is
 * stated ({@link Network}), using the <b>real sizes</b> of what the system published (every playlist and segment is
 * fetched from the URLs video-service hands out). Time is simulated, so the result is the same on any machine: it
 * counts bytes before the first frame and stalls (the buffer ran dry), not wall-clock time.
 * <p>
 * A player picks a stream at the start: the highest whose bandwidth fits 80% of what it measures. Only with a
 * multivariant playlist (the {@code abr} output) does it switch afterwards: before each segment, by the throughput
 * it measured on the last one (as hls.js does, simplified). Whole files ({@code original}, {@code renditions}) play
 * as progressive downloads: modelled as pieces of 2 s of media, each of the file's average size per 2 s.
 */
public final class Player {

    /** A piece of media a player downloads: seconds of media and its size in bytes. */
    public record Piece(double seconds, long bytes) {
    }

    /** One stream (a rung of the ladder) as published. */
    public record Stream(String name, long bandwidth, List<Piece> pieces, long playlistBytes) {
    }

    /** What a video offers a player: its streams, highest first, and whether a player can switch between them. */
    public record Offer(String kind, boolean canSwitch, long masterBytes, List<Stream> streams) {
    }

    /** Bandwidth (bits/s) {@code before} until {@code dropAt} seconds in, then {@code after}. */
    public record Network(double before, double dropAt, double after) {

        double at(double t) {
            return t < dropAt ? before : after;
        }

        /** Seconds to download {@code bytes} starting at {@code t}. */
        double download(double t, long bytes) {
            double bits = bytes * 8.0;
            double now = t;
            if (now < dropAt) {
                double untilDrop = (dropAt - now) * before;
                if (bits <= untilDrop) {
                    return bits / before;
                }
                bits -= untilDrop;
                now = dropAt;
            }
            return (now - t) + bits / after;
        }
    }

    /**
     * How playback went.
     *
     * @param startupBytes  bytes downloaded before the first frame (playlists included)
     * @param stalls        times the buffer ran dry after playback started
     * @param stalledSeconds how long playback was frozen in all
     * @param played        the stream each piece came from
     */
    public record Result(long startupBytes, double startupSeconds, int stalls, double stalledSeconds,
                         List<String> played) {
    }

    /** Seconds of media a player keeps ahead at most (hls.js's maxBufferLength is 30 s). */
    private static final double MAX_BUFFER = 30;
    private static final double SAFETY = 0.8;

    private Player() {
    }

    /** Fetches everything a video offers (through {@code viewer}) and records the sizes. */
    public static Offer load(JsonNode playback, Viewer viewer) {
        var kind = playback.get("kind").asString();
        var streams = new ArrayList<Stream>();
        long masterBytes = 0;
        if (playback.hasNonNull("masterUrl")) {
            var masterUrl = playback.get("masterUrl").asString();
            var master = viewer.ok(masterUrl);
            masterBytes = master.body().length;
            long bandwidth = 0;
            for (var line : master.text().split("\n")) {
                if (line.startsWith("#EXT-X-STREAM-INF:")) {
                    bandwidth = Long.parseLong(attribute(line, "BANDWIDTH"));
                } else if (!line.isBlank() && !line.startsWith("#")) {
                    var url = URI.create(masterUrl).resolve(line.trim()).toString();
                    streams.add(mediaPlaylist(line.trim().split("/")[0], bandwidth, url, viewer));
                }
            }
        } else {
            double duration = playback.get("durationSeconds").asDouble();
            for (var variant : playback.withArray("variants")) {
                var name = variant.get("name").asString();
                long bandwidth = variant.get("bandwidth").asLong();
                var url = variant.get("url").asString();
                if (variant.get("container").asString().equals("hls")) {
                    streams.add(mediaPlaylist(name, bandwidth, url, viewer));
                } else {
                    long size = viewer.ok(url).body().length;
                    var pieces = new ArrayList<Piece>();
                    int count = (int) Math.ceil(duration / 2);
                    for (int i = 0; i < count; i++) {
                        double seconds = Math.min(2, duration - 2 * i);
                        pieces.add(new Piece(seconds, Math.round(size * seconds / duration)));
                    }
                    streams.add(new Stream(name, bandwidth == 0 ? Math.round(size * 8 / duration) : bandwidth,
                            pieces, 0));
                }
            }
        }
        streams.sort(Comparator.comparingLong(Stream::bandwidth).reversed());
        return new Offer(kind, playback.hasNonNull("masterUrl"), masterBytes, streams);
    }

    private static Stream mediaPlaylist(String name, long bandwidth, String url, Viewer viewer) {
        var playlist = viewer.ok(url);
        var pieces = new ArrayList<Piece>();
        double seconds = 0;
        for (var line : playlist.text().split("\n")) {
            if (line.startsWith("#EXTINF:")) {
                seconds = Double.parseDouble(line.substring(8, line.indexOf(',')));
            } else if (!line.isBlank() && !line.startsWith("#")) {
                var segment = viewer.ok(URI.create(url).resolve(line.trim()).toString());
                pieces.add(new Piece(seconds, segment.body().length));
            }
        }
        return new Stream(name, bandwidth, pieces, playlist.body().length);
    }

    /** Plays the offer over the network. */
    public static Result play(Offer offer, Network network) {
        double t = 0, buffer = 0, stalled = 0;
        int stalls = 0;
        boolean playing = false, started = false;
        long bytes = offer.masterBytes(), startupBytes = 0;
        double startupSeconds = 0;
        double estimate = network.at(0);
        var start = pick(offer, estimate);
        bytes += start.playlistBytes();
        t += network.download(t, offer.masterBytes() + start.playlistBytes());
        var current = start;
        var played = new ArrayList<String>();
        int pieces = start.pieces().size();
        for (int i = 0; i < pieces; i++) {
            if (offer.canSwitch()) {
                var next = pick(offer, estimate);
                if (next != current) {
                    bytes += next.playlistBytes();
                    double fetch = network.download(t, next.playlistBytes());
                    t += fetch;
                    if (playing) {
                        buffer -= fetch;
                    }
                    current = next;
                }
            }
            if (buffer > MAX_BUFFER) {       // full: wait before fetching more
                t += buffer - MAX_BUFFER;
                buffer = MAX_BUFFER;
            }
            var piece = current.pieces().get(i);
            double download = network.download(t, piece.bytes());
            if (playing) {
                if (buffer >= download) {
                    buffer -= download;
                } else {
                    stalls++;
                    stalled += download - buffer;
                    buffer = 0;
                }
            }
            t += download;
            bytes += piece.bytes();
            buffer += piece.seconds();
            played.add(current.name());
            if (!started) {
                started = true;
                startupBytes = bytes;
                startupSeconds = t;
            }
            playing = true;
            estimate = piece.bytes() * 8.0 / download;
        }
        return new Result(startupBytes, startupSeconds, stalls, stalled, played);
    }

    private static Stream pick(Offer offer, double estimate) {
        for (var stream : offer.streams()) {
            if (stream.bandwidth() <= SAFETY * estimate) {
                return stream;
            }
        }
        return offer.streams().getLast();
    }

    private static String attribute(String line, String name) {
        for (var part : line.substring(line.indexOf(':') + 1).split(",")) {
            if (part.startsWith(name + "=")) {
                return part.substring(name.length() + 1);
            }
        }
        throw new IllegalArgumentException(name + " missing in " + line);
    }
}
