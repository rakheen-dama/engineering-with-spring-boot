package com.engineeringwithspringboot.showcase.uber.location.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.location.support.Contract;
import com.engineeringwithspringboot.showcase.uber.location.support.LocationTest;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The docs this service gives out say what contracts/openapi/public-api.yaml says about it: no more, no less. */
class ApiDocsTest extends LocationTest {

    @Test
    void theDocsAreTheContract() {
        var docs = api.get(null, "/v3/api-docs").body();

        var promised = operations(Contract.publicApi(), true);
        assertThat(promised).hasSize(3);
        assertThat(operations(docs, false).keySet()).isEqualTo(promised.keySet());
        promised.forEach((name, contract) -> {
            var ours = operations(docs, false).get(name);
            assertThat(ours.required("operationId")).as(name).isEqualTo(contract.required("operationId"));
            assertThat(parameters(docs, name, ours)).as("parameters of %s", name)
                    .isEqualTo(parameters(Contract.publicApi(), name, contract));
            assertThat(new TreeSet<>(ours.required("responses").propertyNames())).as("answers of %s", name)
                    .isEqualTo(contract.required("responses").propertyNames().stream().filter(status -> !status.equals("403"))      // the gateway's
                            .collect(Collectors.toCollection(TreeSet::new)));
            same(name + " request", Contract.publicApi(), contract.at("/requestBody/content/application~1json/schema"),
                    docs, ours.at("/requestBody/content/application~1json/schema"));
            contract.required("responses").properties().forEach(answer -> {
                if (answer.getKey().startsWith("2")) {
                    same(name + " " + answer.getKey(), Contract.publicApi(),
                            answer.getValue().at("/content/application~1json/schema"), docs,
                            anyContent(ours.required("responses").required(answer.getKey())));
                }
            });
        });
        assertThat(docs.toString()).doesNotContain("X-User-Id", "/internal").contains("X-Acting-As");
    }

    /** The same fields, all the way down, and for requests the same required ones. */
    private static void same(String where, JsonNode contract, JsonNode promised, JsonNode docs, JsonNode given) {
        promised = resolve(contract, promised);
        given = resolve(docs, given);
        if (promised.has("properties")) {
            var fields = new TreeSet<>(promised.required("properties").propertyNames());
            assertThat(new TreeSet<>(given.path("properties").propertyNames())).as(where).isEqualTo(fields);
            if (where.endsWith("request")) {
                assertThat(names(given.required("required"))).as("required in %s", where)
                        .isEqualTo(names(promised.required("required")));
            }
            for (var field : fields) {
                same(where + " ." + field, contract, promised.required("properties").required(field), docs,
                        given.required("properties").required(field));
            }
        } else if (promised.has("items")) {
            same(where + "[]", contract, promised.required("items"), docs, given.path("items"));
        } else if (promised.has("enum")) {
            assertThat(names(given.path("enum"))).as(where).isEqualTo(names(promised.required("enum")));
        }
    }

    private static JsonNode resolve(JsonNode all, JsonNode schema) {
        while (schema.has("$ref") || schema.has("oneOf")) {
            schema = schema.has("$ref") ? all.at(schema.required("$ref").asString().substring(1)) : schema.required("oneOf").get(0);
        }
        return schema;
    }

    private static TreeSet<String> names(JsonNode list) {
        var names = new TreeSet<String>();
        list.forEach(name -> names.add(name.asString()));
        return names;
    }

    private static JsonNode anyContent(JsonNode response) {
        var content = response.path("content");
        return content.isEmpty() ? content : content.iterator().next().path("schema");
    }

    /** The operation's own, and those that its path has for all of them. {@code name}: "get /api/dispatch/drivers". */
    private static TreeSet<String> parameters(JsonNode all, String name, JsonNode operation) {
        var names = new TreeSet<String>();
        var path = all.required("paths").required(name.substring(name.indexOf(' ') + 1));
        for (var parameters : new JsonNode[] {path.path("parameters"), operation.path("parameters")}) {
            parameters.forEach(parameter -> {
                var resolved = resolve(all, parameter);
                names.add(resolved.required("in").asString() + " " + resolved.required("name").asString());
            });
        }
        return names;
    }

    private static TreeMap<String, JsonNode> operations(JsonNode docs, boolean oursOnly) {
        var operations = new TreeMap<String, JsonNode>();
        docs.required("paths").properties().forEach(path -> path.getValue().properties().forEach(operation -> {
            if (!oursOnly || operation.getValue().path("x-service").asString("").equals("location-service")) {
                operations.put(operation.getKey() + " " + path.getKey(), operation.getValue());
            }
        }));
        return operations;
    }
}
