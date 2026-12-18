package com.engineeringwithspringboot.showcase.dashboard.catalog;

import com.engineeringwithspringboot.showcase.dashboard.ApiException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * An app's documents, read from a fixed list of names (never a path from a request), and its QA summary: the "Latest
 * run" paragraph of {@code qa/QA.md} and the newest local report folder.
 */
@Component
public class AppFiles {

    /** The documents the dashboard shows, by name. */
    public static final Map<String, String> DOCS = docs();
    private static final long MAX_DOC = 1024 * 1024;
    private static final Pattern REPORT = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}-\\d{4}-(local|k3d)$");
    private static final Pattern PASSED = Pattern.compile("(\\d+) of (\\d+) journeys");
    private static final Pattern DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    public record Qa(String summary, String badge, String date) {
    }

    public record Report(String folder, String markdown) {
    }

    private final ShowcaseRoot root;

    public AppFiles(ShowcaseRoot root) {
        this.root = root;
    }

    private static Map<String, String> docs() {
        var docs = new LinkedHashMap<String, String>();
        docs.put("README", "README.md");
        docs.put("ORIGIN", "ORIGIN.md");
        docs.put("ACCEPTANCE", "ACCEPTANCE.md");
        docs.put("DEPLOYMENT", "deploy/DEPLOYMENT.md");
        docs.put("QA", "qa/QA.md");
        return docs;
    }

    /** The names of the documents this app has. */
    public List<String> available(String id) {
        var result = new ArrayList<String>();
        DOCS.forEach((name, file) -> confined(id, file).ifPresent(p -> result.add(name)));
        return result;
    }

    public String doc(String id, String name) {
        var file = DOCS.get(name);
        if (file == null) {
            throw ApiException.notFound("no document " + name + " (one of " + DOCS.keySet() + ")");
        }
        var path = confined(id, file).orElseThrow(() -> ApiException.notFound(id + " has no " + file));
        return read(path);
    }

    /**
     * The first paragraph that starts with "**Latest run" in qa/QA.md, and "8/8" when it says "8 of 8 journeys".
     * Empty when the file is missing or can't be read (too large, say): the catalogue lists every app whatever one
     * app's QA file holds. Asked for directly ({@link #doc}), the same file is still refused with its reason.
     */
    public Optional<Qa> qa(String id) {
        try {
            return confined(id, "qa/QA.md").map(this::read).map(AppFiles::summarize);
        } catch (ApiException e) {
            return Optional.empty();
        }
    }

    static Qa summarize(String markdown) {
        var paragraphs = markdown.split("\\n\\s*\\n");
        var summary = Stream.of(paragraphs).map(String::strip).filter(p -> p.startsWith("**Latest run")).findFirst()
                .orElse(Stream.of(paragraphs).map(String::strip).filter(p -> !p.startsWith("#") && !p.isEmpty())
                        .findFirst().orElse(""));
        var flat = summary.replaceAll("\\s+", " ");
        var passed = PASSED.matcher(flat);
        var badge = passed.find() ? passed.group(1) + "/" + passed.group(2) : null;
        var date = DATE.matcher(flat);
        return new Qa(flat, badge, date.find() ? date.group() : null);
    }

    /** The newest {@code qa/reports/<yyyy-mm-dd-hhmm>-<env>/report.md}; reports stay on this machine (git-ignored). */
    public Report latestReport(String id) {
        var reports = confined(id, "qa/reports").filter(Files::isDirectory)
                .orElseThrow(() -> ApiException.notFound(id + " has no local QA reports (they are git-ignored: only "
                        + "runs on this machine have them)"));
        try (var folders = Files.list(reports)) {
            var newest = folders.filter(Files::isDirectory)
                    .filter(f -> REPORT.matcher(f.getFileName().toString()).matches())
                    .filter(f -> Files.isRegularFile(f.resolve("report.md")))
                    .max(Comparator.comparing(f -> f.getFileName().toString()))
                    .orElseThrow(() -> ApiException.notFound(id + " has no QA report with a report.md"));
            var file = confined(id, "qa/reports/" + newest.getFileName() + "/report.md")
                    .orElseThrow(() -> ApiException.notFound("report not readable"));
            return new Report(newest.getFileName().toString(), read(file));
        } catch (IOException e) {
            throw ApiException.notFound("can't list " + id + "'s QA reports");
        }
    }

    /** {@code showcase/<id>/<relative>}, if it exists and its real path is inside the app's folder. */
    private Optional<Path> confined(String id, String relative) {
        try {
            var dir = root.showcase().resolve(id);
            var candidate = dir.resolve(relative);
            if (!Files.exists(candidate)) {
                return Optional.empty();
            }
            var real = candidate.toRealPath();
            return real.startsWith(dir.toRealPath()) ? Optional.of(real) : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private String read(Path path) {
        try {
            if (Files.size(path) > MAX_DOC) {
                throw ApiException.unprocessable(root.repo().relativize(path) + " is larger than 1 MB");
            }
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw ApiException.notFound("can't read " + root.repo().relativize(path));
        }
    }
}
