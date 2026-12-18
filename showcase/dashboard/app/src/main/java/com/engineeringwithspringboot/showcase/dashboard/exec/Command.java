package com.engineeringwithspringboot.showcase.dashboard.exec;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/**
 * One command from the allow-list: an argv array (never a shell string), the folder it runs in and its time limit.
 * {@code display} is the argv as people read it: paths relative to the repo, executables by name.
 */
public record Command(List<String> argv, Path cwd, Duration timeout, List<String> display) {

    public Command {
        argv = List.copyOf(argv);
        display = List.copyOf(display);
    }

    public String displayLine() {
        return String.join(" ", display);
    }
}
