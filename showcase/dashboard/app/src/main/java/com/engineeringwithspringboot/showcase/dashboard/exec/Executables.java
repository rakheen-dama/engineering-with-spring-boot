package com.engineeringwithspringboot.showcase.dashboard.exec;

import com.engineeringwithspringboot.showcase.dashboard.ApiException;
import com.engineeringwithspringboot.showcase.dashboard.DashboardProperties;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Finds docker, helm, kubectl and k3d on the PATH (with {@code dashboard.path-prepend} first) and gives every child
 * process that same PATH. ProcessBuilder would search the JVM's own PATH for argv[0], so the dashboard resolves the
 * executable itself and always runs an absolute path.
 */
@Component
public class Executables {

    private final List<Path> path;
    private final String pathValue;

    @Autowired
    public Executables(DashboardProperties properties) {
        this(properties, System.getenv("PATH"));
    }

    /** With a given PATH in place of the inherited one: tests leave a tool out. */
    public Executables(DashboardProperties properties, String inherited) {
        var dirs = new ArrayList<String>();
        if (!properties.pathPrepend().isBlank()) {
            dirs.addAll(List.of(properties.pathPrepend().split(File.pathSeparator)));
        }
        if (inherited != null) {
            dirs.addAll(List.of(inherited.split(File.pathSeparator)));
        }
        // One filtered list for both the lookups and the children's PATH: an empty or relative entry would make a
        // child search its working directory, so neither is kept.
        this.path = dirs.stream().filter(d -> !d.isBlank()).map(Path::of).filter(Path::isAbsolute).distinct().toList();
        this.pathValue = String.join(File.pathSeparator, path.stream().map(Path::toString).toList());
    }

    /** The absolute path of a tool, or a 503-style refusal naming what is missing. */
    public Path resolve(String name) {
        return find(name).orElseThrow(() ->
                new ApiException(HttpStatus.SERVICE_UNAVAILABLE, name + " is not installed (not found on the PATH)"));
    }

    public boolean has(String name) {
        return find(name).isPresent();
    }

    /** The first regular, executable file of that name on the PATH (a directory named so doesn't count). */
    public Optional<Path> find(String name) {
        for (var dir : path) {
            var candidate = dir.resolve(name);
            if (Files.isRegularFile(candidate) && Files.isExecutable(candidate)) {
                return Optional.of(candidate.toAbsolutePath());
            }
        }
        return Optional.empty();
    }

    /** The PATH every command gets. */
    public String pathValue() {
        return pathValue;
    }
}
