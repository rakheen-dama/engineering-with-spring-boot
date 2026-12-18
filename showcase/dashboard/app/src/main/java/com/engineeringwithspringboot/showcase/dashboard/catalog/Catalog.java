package com.engineeringwithspringboot.showcase.dashboard.catalog;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * {@code showcase/catalog.yaml}, re-read whenever the file changes (the orchestrator edits it while the dashboard
 * runs). Only the keys the dashboard uses are read; unknown keys are ignored. Ids that don't look like an id are
 * skipped, so nothing in the file can become a path segment it shouldn't be.
 */
@Component
public class Catalog {

    public static final Pattern ID = Pattern.compile("^[a-z0-9-]{1,40}$");

    public record App(String id, String title, String type, String source, String status) {
    }

    public record Contents(String repoUrl, int portBase, List<App> apps) {

        public Optional<App> app(String id) {
            return apps.stream().filter(a -> a.id().equals(id)).findFirst();
        }
    }

    private final Path file;
    private FileTime readAt;
    private Contents contents;

    public Catalog(ShowcaseRoot root) {
        this.file = root.showcase().resolve("catalog.yaml");
    }

    public synchronized Contents contents() {
        try {
            var modified = Files.getLastModifiedTime(file);
            if (contents == null || !modified.equals(readAt)) {
                contents = parse(Files.readString(file));
                readAt = modified;
            }
            return contents;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The app with this id, if the id is well-formed and in the catalogue. */
    public Optional<App> app(String id) {
        if (id == null || !ID.matcher(id).matches()) {
            return Optional.empty();
        }
        return contents().app(id);
    }

    static Contents parse(String yaml) {
        Map<String, Object> root = new Yaml(new SafeConstructor(new LoaderOptions())).load(yaml);
        if (root == null) {
            return new Contents("", 31100, List.of());
        }
        var defaults = map(root.get("defaults"));
        var apps = new ArrayList<App>();
        if (root.get("apps") instanceof List<?> list) {
            for (var item : list) {
                var app = map(item);
                var id = string(app.get("id"));
                if (ID.matcher(id).matches()) {
                    apps.add(new App(id, string(app.get("title")), string(app.get("type")), string(app.get("source")),
                            string(app.get("status"))));
                }
            }
        }
        var portBase = defaults.get("port_base") instanceof Number n ? n.intValue() : 31100;
        return new Contents(string(defaults.get("repo_url")), portBase, List.copyOf(apps));
    }

    private static Map<String, Object> map(Object value) {
        var result = new LinkedHashMap<String, Object>();
        if (value instanceof Map<?, ?> m) {
            m.forEach((k, v) -> result.put(String.valueOf(k), v));
        }
        return result;
    }

    private static String string(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
