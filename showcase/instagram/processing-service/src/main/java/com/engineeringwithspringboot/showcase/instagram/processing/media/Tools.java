package com.engineeringwithspringboot.showcase.instagram.processing.media;

import com.engineeringwithspringboot.showcase.instagram.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Interrupted;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Killed;
import com.engineeringwithspringboot.showcase.instagram.processing.support.OurFault;
import com.engineeringwithspringboot.showcase.instagram.processing.support.OwnSecrets;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.lang.ProcessBuilder.Redirect;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Runs ffmpeg and ffprobe on files that strangers sent (youtube/docs-media.md, "Options in every run"). Each process starts with an
 * empty environment, and {@link OwnSecrets} keeps it from ours; opens nothing but files, in a few known formats, so a playlist can't send it
 * anywhere; works with one thread; and has limits on time, CPU, memory, output and open files. When memory runs out it is the
 * first to go. Waiting for one can be interrupted, which kills it. What it says goes into the log and nowhere else.
 */
@Component
public class Tools {

    private static final Logger log = LoggerFactory.getLogger(Tools.class);

    private static final int LARGEST_PICTURE = 2_088_960;             // 1920 x 1088: H.264 stores 1080 rows as 1088
    private static final int LARGEST_PICTURE_TO_NAME = 67_108_864;       // so that the check can say how large it is
    private static final String MEMORY = "500000000";                 // private memory; address space would be much more
    /** For each thread: with the usual 8 MB the thirty threads of a photo took half of {@link #MEMORY} without using it. */
    private static final String STACK = "1048576";
    /**
     * The CPU limit is a signal first, again every second, and a kill only 5 s later. ffprobe ends by the signal. ffmpeg ends
     * with 255 when it can stop, and with 123 at the fourth signal.
     */
    private static final Set<Integer> ENDED_BY_A_LIMIT = Set.of(255, 123, 128 + 24, 128 + 25);     // …, SIGXCPU, SIGXFSZ
    /** And not by us: memory ran out, whoever used it. */
    private static final int KILLED = 128 + 9;
    /** What prlimit and choom end with when they can't start it. */
    private static final Set<Integer> NOT_STARTED = Set.of(126, 127);
    /** How a line begins when one of those two says why, whatever it is. ffmpeg hasn't said anything then. */
    private static final List<String> NOT_FFMPEG = List.of("prlimit: ", "choom: ");
    /**
     * What ffmpeg says when its own memory has no room for another thread's stack, and also when the container may not have another thread.
     * The container counts those it refused, so the two can be told apart.
     */
    private static final String NO_THREAD = "pthread_create() failed";
    private static final Path REFUSED_THREADS = Path.of("/sys/fs/cgroup/pids.events");
    /**
     * How a line ends that is about our disk or our files. Only words that ffmpeg has from the system and not from what is in a
     * file: decoders say -1 of what they can't read, which is "Operation not permitted" to the system, and others use more of
     * its numbers. So a line about decoding doesn't count either.
     */
    private static final List<String> OUR_WORDS = List.of("No space left on device", "Disk quota exceeded",
            "Read-only file system", "No such file or directory", "Permission denied", "Too many open files",
            "Stale file handle", "Encoder not found");
    private static final List<String> DECODING = List.of("to decoder: ", "Decoding error: ");
    private static final String CANT_READ = "Input/output error";          // also said of a file that ends too early

    private static final String NO_MEMORY = "Cannot allocate memory";
    /** In whatever place it says so. */
    private static final List<String> MATTERS = Stream.of(OUR_WORDS, Cutter.CUT_OFF, List.of(NO_THREAD, CANT_READ, NO_MEMORY, Check.TOO_LARGE))
            .flatMap(List::stream).toList();

    /** The file's doing: it ran and didn't end well. (What is ours is an {@link OurFault}.) {@code limit}: one of the limits ended it, so the file may be fine but too much. */
    public static final class Failed extends RuntimeException {

        private final boolean limit;
        private final String said;

        Failed(boolean limit, String said) {
            super(limit ? "ended by a limit" : "ended with an error", null, false, false);
            this.limit = limit;
            this.said = said;
        }

        boolean limit() {
            return limit;
        }

        boolean said(String text) {
            return said.contains(text);
        }

        Unusable as(Reason reason) {
            return new Unusable(limit ? Reason.TOO_DEMANDING : reason);
        }
    }

    /** Reads what a process prints; called on a thread of its own. */
    interface Reader<T> {

        T read(InputStream in) throws IOException;
    }

    private final ProcessingProperties.Media settings;
    private final MeterRegistry meters;
    private final Path refusedThreads;

    @Autowired
    Tools(ProcessingProperties properties, MeterRegistry meters) {
        this(properties, meters, REFUSED_THREADS);
    }

    Tools(ProcessingProperties properties, MeterRegistry meters, Path refusedThreads) {
        this.refusedThreads = refusedThreads;
        this.settings = properties.media();
        this.meters = meters;
        if (settings.prlimit().isBlank() || settings.choom().isBlank()) {
            log.warn("ffmpeg runs without limits on memory, CPU and files: PRLIMIT or CHOOM is empty");
        }
        for (var tool : List.of(settings.ffmpeg(), settings.ffprobe())) {       // a wrong path is found now, not by a file
            var version = run("version", List.of(tool, "-version"), limits(Duration.ofSeconds(30), 0), Tools::text).printed();
            log.info("{}", version.lines().findFirst().orElse("?"));
        }
        if (!run("encoders", List.of(settings.ffmpeg(), "-hide_banner", "-encoders"), limits(Duration.ofSeconds(30), 0), Tools::text)
                .printed().contains(" libwebp ")) {
            log.error("this ffmpeg can't write WebP: no photo and no video can be made with it");
        }
    }

    /** Where every input is named: before each {@code -i}, and before ffprobe's file. These are our own: cut from a video. */
    static List<String> open() {
        return open(Format.MATROSKA);
    }

    static List<String> open(Format format) {
        return open(format, LARGEST_PICTURE);
    }

    static List<String> openAnySize(Format format) {
        return open(format, LARGEST_PICTURE_TO_NAME);
    }

    /** As this one format and no other: no playlists, and nothing but files. */
    static List<String> open(Format format, int pixels) {
        return List.of("-protocol_whitelist", "file", "-format_whitelist", format.reader(), "-max_pixels",
                Integer.toString(pixels), "-threads", "1");
    }

    <T> T ffprobe(String what, Limits limits, List<String> arguments, Reader<T> reader) {
        var command = new ArrayList<>(List.of(settings.ffprobe(), "-v", "error"));
        command.addAll(arguments);
        return run(what, command, limits, reader).printed();
    }

    /** @return what it said: some things it only mentions */
    String ffmpeg(String what, Limits limits, List<String> arguments) {
        var command = new ArrayList<>(List.of(settings.ffmpeg(), "-hide_banner", "-nostdin", "-loglevel", "error", "-y",
                "-filter_threads", "1", "-filter_complex_threads", "1"));
        command.addAll(arguments);
        return run(what, command, limits, null).said();
    }

    static Limits limits(Duration time, long fileBytes) {
        return new Limits(time, Duration.ofSeconds(60), fileBytes);
    }

    private List<String> limited(List<String> command, Limits limits) {
        var all = new ArrayList<String>();
        if (!settings.choom().isBlank()) {
            all.addAll(List.of(settings.choom(), "-n", "1000", "--"));
        }
        if (!settings.prlimit().isBlank()) {
            all.addAll(List.of(settings.prlimit(), "--data=" + MEMORY, "--stack=" + STACK, "--cpu=" + limits.cpu().toSeconds() + ":" + (limits.cpu().toSeconds() + 5),
                    "--fsize=" + limits.fileBytes(), "--nofile=64", "--core=0", "--"));
        }
        all.addAll(command);
        return all;
    }

    private record Ran<T>(T printed, String said) {
    }

    private <T> Ran<T> run(String what, List<String> command, Limits limits, Reader<T> reader) {
        var builder = new ProcessBuilder(limited(command, limits))
                .redirectInput(Redirect.from(Path.of("/dev/null").toFile()))
                .redirectOutput(reader == null ? Redirect.DISCARD : Redirect.PIPE);
        builder.environment().clear();
        long refusedBefore = refusedThreads();
        long started = System.nanoTime();
        var outcome = "failed";
        Process process;
        try {
            process = builder.start();
        } catch (IOException e) {
            log.error("can't start {}: {}", command.getFirst(), e.toString());
            throw new OurFault("can't start " + what);
        }
        try {
            var said = new Output<>(process.getErrorStream(), in -> Said.read(in, MATTERS));
            var printed = reader == null ? null : new Output<>(process.getInputStream(), reader);
            boolean ended = process.waitFor(limits.time().toMillis(), TimeUnit.MILLISECONDS);
            if (!ended || process.exitValue() != 0) {
                if (!ended) {
                    process.destroyForcibly().waitFor();
                }
                var words = said.get();
                if (printed != null) {
                    printed.await();
                    if (printed.failure instanceof Failed tooMuch) {      // we stopped reading, and that ended it
                        throw tooMuch;
                    }
                }
                boolean noThread = words.contains(NO_THREAD);
                boolean crowded = noThread && (settings.prlimit().isBlank() || refusedThreads() > refusedBefore);
                boolean limit = !ended || ENDED_BY_A_LIMIT.contains(process.exitValue()) || words.contains(NO_MEMORY) || noThread;
                log.warn("{} {}: {}", what, ended ? "ended with " + process.exitValue() : "took longer than " + limits.time(),
                        words.strip());
                if (ended && process.exitValue() == KILLED) {
                    throw new Killed(what + " was killed");
                }
                if (ended && (crowded || ours(process.exitValue(), words, command))) {
                    throw new OurFault(what + " failed on our side");
                }
                throw new Failed(limit, words);
            }
            var result = new Ran<>(printed == null ? null : printed.get(), said.get());
            outcome = "done";
            return result;
        } catch (InterruptedException e) {
            outcome = "interrupted";
            throw new Interrupted();
        } finally {
            kill(process);                          // only after this may its files be deleted
            Timer.builder("media.processes").description("ffmpeg and ffprobe runs").tag("what", what).tag("outcome", outcome)
                    .register(meters).record(System.nanoTime() - started, TimeUnit.NANOSECONDS);
        }
    }

    private static boolean ours(int exit, String words, List<String> command) {
        if (NOT_STARTED.contains(exit) || NOT_FFMPEG.stream().anyMatch(words::startsWith)) {
            return true;
        }
        var lines = words.lines().map(String::strip).filter(l -> DECODING.stream().noneMatch(l::contains)).toList();
        return lines.stream().anyMatch(l -> OUR_WORDS.stream().anyMatch(l::endsWith))
                || lines.stream().anyMatch(l -> l.endsWith(CANT_READ)) && !readable(input(command));
    }

    /** By the whole container, so far; 0 where nobody counts them. */
    private long refusedThreads() {
        try {
            return Files.readAllLines(refusedThreads).stream().filter(l -> l.startsWith("max ")).mapToLong(l -> Long.parseLong(l.substring(4).strip()))
                    .findFirst().orElse(0);
        } catch (IOException e) {
            return 0;
        }
    }

    /** After {@code -i}; ffprobe has it at the end. */
    private static Path input(List<String> command) {
        int at = command.indexOf("-i");
        return Path.of(at < 0 ? command.getLast() : command.get(at + 1));
    }

    private static boolean readable(Path file) {
        try (var in = Files.newInputStream(file)) {
            in.transferTo(OutputStream.nullOutputStream());
            return true;
        } catch (IOException e) {
            log.error("can't read {}: {}", file, e.toString());
            return false;
        }
    }

    private static void kill(Process process) {
        if (process.isAlive()) {
            process.destroyForcibly();
            process.onExit().join();
        }
    }

    /** All of a process's output, read while it runs: a full pipe would stop it. */
    private static final class Output<T> {

        private final Thread thread;
        private volatile T value;
        private volatile Exception failure;

        Output(InputStream in, Reader<T> reader) {
            this.thread = Thread.ofPlatform().daemon().start(() -> {       // a pipe's read would hold a virtual one's carrier
                try (in) {
                    value = reader.read(in);
                } catch (IOException | RuntimeException e) {
                    failure = e;                   // closing the pipe ends a process that goes on writing
                }
            });
        }

        void await() throws InterruptedException {
            thread.join();
        }

        T get() throws InterruptedException {
            await();
            if (failure instanceof RuntimeException e) {
                throw e;
            }
            if (failure != null) {
                throw new UncheckedIOException((IOException) failure);
            }
            return value;
        }
    }

    /** All of it, up to 1 MB: more is a file made to be a nuisance. */
    static String text(InputStream in) throws IOException {
        var all = new ByteArrayOutputStream();
        var buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) >= 0; ) {
            if (all.size() + n > Limits.MB) {
                throw new Failed(true, "printed more than 1 MB");
            }
            all.write(buffer, 0, n);
        }
        return all.toString(StandardCharsets.UTF_8);
    }
}
