package com.engineeringwithspringboot.showcase.instagram.processing.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** compose.yaml, so that the tests run the images, the settings and the limits the app runs with. */
public final class Compose {

    private static final Pattern VARIABLE = Pattern.compile("\\$\\{([A-Z_]+)(:-([^}]*)|:\\?[^}]*)?}");
    private static final Map<String, Map<String, Object>> SERVICES = read();

    private Compose() {
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, Object>> read() {
        try {
            var loader = new LoaderOptions();
            loader.setMaxAliasesForCollections(50);
            Map<String, Object> file = new Yaml(new SafeConstructor(loader)).load(Files.readString(Path.of("../compose.yaml")));
            return (Map<String, Map<String, Object>>) file.get("services");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static String image(String service) {
        return get(service, "image");
    }

    @SuppressWarnings("unchecked")
    public static <T> T get(String service, String key) {
        return (T) SERVICES.get(service).get(key);
    }

    public static Map<String, String> environment(String service) {
        var all = new LinkedHashMap<String, String>();
        Compose.<Map<String, Object>>get(service, "environment").forEach((name, value) -> all.put(name, fill(String.valueOf(value))));
        return all;
    }

    static Map<String, String> environmentOrNone(String service) {
        return SERVICES.get(service).containsKey("environment") ? environment(service) : Map.of();
    }

    public static List<String> command(String service) {
        return get(service, "command");
    }

    /** {@code 1536m} in bytes. */
    public static long memory(String service) {
        return Long.parseLong(Compose.<String>get(service, "mem_limit").replace("m", "")) << 20;
    }

    public static long nanoCpus(String service) {
        return (long) (((Number) get(service, "cpus")).doubleValue() * 1_000_000_000L);
    }

    /** What run.sh would generate. */
    public static String secret(String variable) {
        return "test-" + variable.toLowerCase().replace('_', '-');
    }

    private static String fill(String value) {
        return VARIABLE.matcher(value).replaceAll(m -> Matcher.quoteReplacement(
                m.group(3) != null ? m.group(3) : secret(m.group(1))));
    }
}
