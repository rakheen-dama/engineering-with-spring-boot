package com.engineeringwithspringboot.showcase.instagram.processing.storage;

import com.engineeringwithspringboot.showcase.instagram.processing.ProcessingProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Space on the work disk: a folder per instance, in it a folder per task. An instance holds a lock on a file in its folder for as
 * long as it lives; the system takes it back when the process ends, however it ends. So the next one to start can tell the
 * folders of those that are gone, and removes them. The others' stay: several instances may share a disk.
 */
@Component
public class WorkFolder implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(WorkFolder.class);
    private static final String INSTANCE = "instance-";
    private static final String TASK = "task-";
    private static final String LOCK = "lock";
    /** Bytes: with less, the disk counts as full. What met its end frees its own files right after that. */
    private static final long ENOUGH = 16L << 20;

    /** Of this process: merely opening and closing their lock files would give the locks up. */
    private static final Set<Path> OURS = ConcurrentHashMap.newKeySet();

    private final Path mine;
    private final FileLock lock;
    private final long enough;

    @Autowired
    WorkFolder(ProcessingProperties properties) throws IOException {
        this(properties, ENOUGH);
    }

    WorkFolder(ProcessingProperties properties, long enough) throws IOException {
        this.enough = enough;
        var root = Files.createDirectories(properties.media().workDir().toAbsolutePath()).toRealPath();
        synchronized (WorkFolder.class) {
            // One at a time, or a folder could be taken for a dead one's before its lock is held.
            try (var starting = FileChannel.open(root.resolve("starting.lock"), StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE); var alone = starting.lock()) {
                removeTheDead(root);
                this.mine = Files.createTempDirectory(root, INSTANCE);
                this.lock = FileChannel.open(mine.resolve(LOCK), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).lock();
                OURS.add(mine);
            }
        }
    }

    private static void removeTheDead(Path root) throws IOException {
        long tasks = 0;
        for (var folder : list(root, INSTANCE)) {
            if (OURS.contains(folder)) {
                continue;
            }
            try (var file = FileChannel.open(folder.resolve(LOCK), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                    var free = file.tryLock()) {
                if (free != null) {                                  // else it is at work
                    long inside = list(folder, TASK).size();
                    tasks += delete(folder) ? inside : 0;
                }
            } catch (IOException e) {
                log.warn("couldn't look into {}: {}", folder, e.toString());
            }
        }
        if (tasks > 0) {
            log.info("emptied the work folder: {} tasks were cut short", tasks);
        }
    }

    private static List<Path> list(Path folder, String prefix) throws IOException {
        try (Stream<Path> all = Files.list(folder)) {
            return all.filter(f -> f.getFileName().toString().startsWith(prefix)).toList();
        }
    }

    /** One task's files; gone when it is closed. */
    public record Space(Path path, long enough, Runnable full) implements AutoCloseable {

        public Path file(String name) {
            return path.resolve(name);
        }

        @Override
        public void close() {
            if (isFull()) {
                full.run();
            }
            delete(path);
        }

        private boolean isFull() {
            try {
                return Files.getFileStore(path).getUsableSpace() < enough;
            } catch (IOException e) {
                return true;
            }
        }
    }

    /** @param full told at the end if there is hardly any room left on the disk then */
    public Space open(Runnable full) {
        try {
            return new Space(Files.createTempDirectory(mine, TASK), enough, full);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** When the service stops; after a kill the next one does it. */
    @Override
    public void close() throws IOException {
        synchronized (WorkFolder.class) {
            delete(mine);
            lock.acquiredBy().close();
            OURS.remove(mine);
        }
    }

    /** Says so in the log if something is still there. */
    private static boolean delete(Path folder) {
        int left = 0;
        IOException last = null;
        try (Stream<Path> files = Files.walk(folder)) {
            for (var file : files.sorted(Comparator.reverseOrder()).toList()) {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException e) {
                    left++;
                    last = e;
                }
            }
        } catch (IOException | UncheckedIOException e) {
            log.warn("couldn't empty {}: {}", folder, e.toString());
            return false;
        }
        if (left > 0) {
            log.warn("couldn't empty {}: {} files are still there, {}", folder, left, last.toString());
        }
        return left == 0;
    }
}
