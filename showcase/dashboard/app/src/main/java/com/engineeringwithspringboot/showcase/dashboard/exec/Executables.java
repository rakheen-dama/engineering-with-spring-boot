package com.engineeringwithspringboot.showcase.dashboard.exec;

import com.engineeringwithspringboot.showcase.dashboard.ApiException;
import com.engineeringwithspringboot.showcase.dashboard.DashboardProperties;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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

    public Executables(DashboardProperties properties) {
        var dirs = new ArrayList<String>();
        if (!properties.pathPrepend().isBlank()) {
            dirs.addAll(List.of(properties.pathPrepend().split(File.pathSeparator)));
        }
        var inherited = System.getenv("PATH");
        if (inherited != null) {
            dirs.addAll(List.of(inherited.split(File.pathSeparator)));
        }
        this.path = dirs.stream().filter(d -> !d.isBlank()).map(Path::of).toList();
        this.pathValue = String.join(File.pathSeparator, dirs);
    }

    /** The absolute path of a tool, or a 503-style refusal naming what is missing. */
    public Path resolve(String name) {
        for (var dir : path) {
            var candidate = dir.resolve(name);
            if (Files.isRegularFile(candidate) && Files.isExecutable(candidate)) {
                return candidate.toAbsolutePath();
            }
        }
        throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, name + " is not installed (not found on the PATH)");
    }

    public boolean has(String name) {
        return path.stream().anyMatch(d -> Files.isExecutable(d.resolve(name)));
    }

    /** The PATH every command gets. */
    public String pathValue() {
        return pathValue;
    }
}
