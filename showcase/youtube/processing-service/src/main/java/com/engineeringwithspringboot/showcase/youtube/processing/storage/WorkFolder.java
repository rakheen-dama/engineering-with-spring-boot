package com.engineeringwithspringboot.showcase.youtube.processing.storage;

import com.engineeringwithspringboot.showcase.youtube.processing.ProcessingProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Space on this instance's own disk, a folder per task. A killed instance leaves its folders behind, so it empties the place
 * when it starts: nobody else may use it.
 */
@Component
public class WorkFolder {

    private static final Logger log = LoggerFactory.getLogger(WorkFolder.class);
    private static final String PREFIX = "task-";

    private final Path root;

    WorkFolder(ProcessingProperties properties) throws IOException {
        this.root = Files.createDirectories(properties.media().workDir().toAbsolutePath());
        try (Stream<Path> left = Files.list(root)) {
            var folders = left.filter(f -> f.getFileName().toString().startsWith(PREFIX)).toList();
            folders.forEach(WorkFolder::delete);
            if (!folders.isEmpty()) {
                log.info("emptied the work folder: {} tasks were cut short", folders.size());
            }
        }
    }

    /** One task's files; gone when it is closed. */
    public record Space(Path path) implements AutoCloseable {

        public Path file(String name) {
            return path.resolve(name);
        }

        @Override
        public void close() {
            delete(path);
        }
    }

    public Space open() {
        try {
            return new Space(Files.createTempDirectory(root, PREFIX));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void delete(Path folder) {
        try (Stream<Path> files = Files.walk(folder)) {
            files.sorted(Comparator.reverseOrder()).forEach(f -> f.toFile().delete());
        } catch (IOException | UncheckedIOException e) {
            log.warn("couldn't empty {}: {}", folder, e.toString());
        }
    }
}
