package com.engineeringwithspringboot.youtube.systemtests.measure;

import com.engineeringwithspringboot.youtube.systemtests.support.Api;
import com.engineeringwithspringboot.youtube.systemtests.support.Hooks;
import com.engineeringwithspringboot.youtube.systemtests.support.Media;
import com.engineeringwithspringboot.youtube.systemtests.support.Player;
import com.engineeringwithspringboot.youtube.systemtests.support.Service;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.youtube.systemtests.support.Uploader;
import com.engineeringwithspringboot.youtube.systemtests.support.Viewer;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The measurement sweeps (README "Results"). Each starts its own systems with the options it compares, on the same
 * Testcontainers infrastructure as the contracts.
 */
@Tag("measurement")
class Measurements {

    private static final Duration PROCESSING = Duration.ofMinutes(5);

    /** Episode 3: stalls against the bandwidth after a drop, per output. Simulated time, so laptop-independent. */
    @Test
    void stallsAgainstBandwidth() {
        var outputs = List.of("renditions", "segments", "abr");
        var offers = new java.util.LinkedHashMap<String, Player.Offer>();
        for (var output : outputs) {
            withSystem(b -> b.set(Service.PROCESSING, "processing.output", output), (system, api, uploader) -> {
                var id = uploader.upload("Sweep", Media.camcorder(120, 2000));
                var video = api.awaitStatus(id, "READY", PROCESSING);
                offers.put(output, Player.load(video.get("playback"), new Viewer()));
            });
        }
        var table = new Table("ep03-stalls", "Episode 3: a 120 s video, 4 Mbit/s, then from 2 s in the bandwidth below",
                "after the drop", "renditions: stalls / frozen", "segments: stalls / frozen",
                "abr: stalls / frozen / mean kbit/s played");
        for (int kbps : new int[] {3000, 2000, 1200, 1000, 800, 600, 400, 300, 250}) {
            var network = new Player.Network(4_000_000, 2, kbps * 1000.0);
            var cells = new java.util.ArrayList<Object>();
            cells.add(kbps + " kbit/s");
            for (var output : outputs) {
                var offer = offers.get(output);
                var result = Player.play(offer, network);
                var cell = "%d / %.0f s".formatted(result.stalls(), result.stalledSeconds());
                if (output.equals("abr")) {
                    cell += " / " + meanKbps(offer, result);
                }
                cells.add(cell);
            }
            table.row(cells.toArray());
        }
        var top = offers.get("abr").streams().getFirst();
        var bottom = offers.get("abr").streams().getLast();
        table.note("Peak bandwidth (BANDWIDTH in the multivariant playlist): top rung %s %d kbit/s, lowest %s %d kbit/s. A player that can't switch stalls once the bandwidth after the drop is below the rung it started on; the frozen time grows as (rung / bandwidth − 1) × the rest of the video, less what it had buffered."
                .formatted(top.name(), top.bandwidth() / 1000, bottom.name(), bottom.bandwidth() / 1000));
        table.write();
    }

    /** Episode 4: wall-clock time from upload to READY against workers, per pipeline. Timing: run on an idle machine. */
    @Test
    void processingTimeAgainstWorkers() {
        var file = Media.camcorder(60, 2000);
        int cores = Runtime.getRuntime().availableProcessors();
        var table = new Table("ep04-processing", "Episode 4: a 60 s video (30 chunks x 3 rungs = 90 transcodes), time to READY",
                "pipeline", "transcode slots", "seconds", "peak transcodes at once", "speed-up vs 1 slot");
        double base = 0;
        for (var config : List.of(new Object[] {"single-job", 4}, new Object[] {"dag", 1}, new Object[] {"dag", 2},
                new Object[] {"dag", 4}, new Object[] {"dag", 8})) {
            var hooks = new Hooks();
            double[] seconds = new double[1];
            int[] peak = new int[1];
            withSystem(b -> b.set(Service.PROCESSING, "processing.pipeline", config[0])
                    .set(Service.PROCESSING, "processing.temporal.transcode-slots", config[1])
                    .bean(Service.PROCESSING, hooks), (system, api, uploader) -> {
                uploader.upload("Warm-up", Media.camcorder(12, 2000));           // JIT, connections, caches
                long start = System.nanoTime();
                var id = uploader.upload("Timed", file);
                api.awaitStatus(id, "READY", PROCESSING);
                seconds[0] = (System.nanoTime() - start) / 1e9;
                peak[0] = hooks.peak(id.toString());
            });
            if (config[0].equals("dag") && (int) config[1] == 1) {
                base = seconds[0];
            }
            table.row(config[0], config[1], "%.1f".formatted(seconds[0]), peak[0],
                    base == 0 ? "–" : "%.2fx".formatted(base / seconds[0]));
        }
        table.note("Machine: %d cores (%s, %s). Prediction for the DAG: split + ⌈90 / min(slots, cores)⌉ × one transcode + packaging; past the cores, more slots only queue ffmpeg processes."
                .formatted(cores, System.getProperty("os.name"), System.getProperty("os.arch")));
        table.write();
    }

    /** Episode 5: bytes sent against where the connection drops, per upload mode. */
    @Test
    void bytesSentAgainstInterruption() throws Exception {
        var file = Media.camcorder(40, 9000);
        long size = Files.size(file);
        long part = 5L * 1024 * 1024;
        var table = new Table("ep05-upload", "Episode 5: an %.1f MB upload, the connection drops once, a new client resumes"
                .formatted(size / 1e6), "drops at", "single-put: sent / file", "multipart: sent / file",
                "prediction single-put / multipart (at most)");
        var sent = new java.util.HashMap<String, double[]>();
        for (var mode : List.of("single-put", "multipart")) {
            var ratios = new double[9];
            withSystem(b -> b.set(Service.VIDEO, "video.upload.mode", mode), (system, api, uploader) -> {
                for (int i = 1; i <= 9; i++) {
                    var first = uploader.start("Sweep", file, size * i / 10);
                    var second = uploader.resume(first.id(), file, Long.MAX_VALUE);
                    ratios[i - 1] = (double) (first.bytesSent() + second.bytesSent()) / size;
                }
            });
            sent.put(mode, ratios);
        }
        for (int i = 1; i <= 9; i++) {
            table.row(i * 10 + "%", "%.2fx".formatted(sent.get("single-put")[i - 1]),
                    "%.2fx".formatted(sent.get("multipart")[i - 1]),
                    "%.2fx / %.2fx".formatted(1 + i / 10.0, 1 + (double) part / size));
        }
        table.note("Parts are 5 MiB. Single PUT: storage keeps nothing of an unfinished request, so 1 + f. Multipart: at most the part in flight is sent twice.");
        table.write();
    }

    private interface Run {
        void run(SystemUnderTest system, Api api, Uploader uploader) throws Exception;
    }

    private static void withSystem(Consumer<SystemUnderTest.Builder> options, Run run) {
        var builder = SystemUnderTest.builder();
        options.accept(builder);
        try (var system = builder.start()) {
            var api = new Api(system.uri(Service.GATEWAY));
            run.run(system, api, new Uploader(api));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String meanKbps(Player.Offer offer, Player.Result result) {
        double bits = 0;
        for (var name : result.played()) {
            var stream = offer.streams().stream().filter(s -> s.name().equals(name)).findFirst().orElseThrow();
            bits += stream.bandwidth();
        }
        return String.format(Locale.ROOT, "%.0f", bits / result.played().size() / 1000);
    }
}
