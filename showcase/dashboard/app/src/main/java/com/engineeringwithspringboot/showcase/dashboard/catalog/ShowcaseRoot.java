package com.engineeringwithspringboot.showcase.dashboard.catalog;

import com.engineeringwithspringboot.showcase.dashboard.DashboardProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.stereotype.Component;

/**
 * Where the repo is: {@code dashboard.root} (run.sh sets {@code SHOWCASE_ROOT}), else the first folder from the working
 * directory upwards that holds {@code showcase/catalog.yaml}. Resolved once, as a real path, so every script path can be
 * checked against it.
 */
@Component
public class ShowcaseRoot {

    private final Path repo;
    private final Path showcase;

    public ShowcaseRoot(DashboardProperties properties) {
        this.repo = resolve(properties.root());
        this.showcase = repo.resolve("showcase");
    }

    static Path resolve(String configured) {
        try {
            if (!configured.isBlank()) {
                var path = Path.of(configured).toRealPath();
                if (!Files.isRegularFile(path.resolve("showcase/catalog.yaml"))) {
                    throw new IllegalStateException("dashboard.root (SHOWCASE_ROOT) " + path
                            + " has no showcase/catalog.yaml");
                }
                return path;
            }
            for (var dir = Path.of("").toRealPath(); dir != null; dir = dir.getParent()) {
                if (Files.isRegularFile(dir.resolve("showcase/catalog.yaml"))) {
                    return dir;
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        throw new IllegalStateException("can't find the repo: set SHOWCASE_ROOT to the folder holding showcase/catalog.yaml");
    }

    public Path repo() {
        return repo;
    }

    public Path showcase() {
        return showcase;
    }
}
