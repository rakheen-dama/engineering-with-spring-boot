package com.engineeringwithspringboot.showcase.uber.ride.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.ride.support.Contract;
import com.engineeringwithspringboot.showcase.uber.ride.support.RideTest;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** The docs this service gives out say what contracts/openapi/public-api.yaml says about it: no more, no less. */
class ApiDocsTest extends RideTest {

    @TestFactory
    List<DynamicTest> theDocsAreTheContract() {
        var docs = api.get(null, "/v3/api-docs").body();

        var promised = operations(Contract.publicApi(), true);
        assertThat(promised).hasSize(15);
        assertThat(operations(docs, false).keySet()).isEqualTo(promised.keySet());
        assertThat(docs.toString()).doesNotContain("X-User-Id", "/actuator", "/internal").contains("X-Acting-As");
        return promised.entrySet().stream().map(operation -> DynamicTest.dynamicTest(operation.getKey(), () -> {
            var name = operation.getKey();
            var contract = operation.getValue();
            var ours = operations(docs, false).get(name);
            assertThat(ours.required("operationId")).as(name).isEqualTo(contract.required("operationId"));
            assertThat(parameters(docs, ours)).as("parameters of %s", name).isEqualTo(parameters(Contract.publicApi(), contract));
            assertThat(new TreeSet<>(ours.required("responses").propertyNames())).as("answers of %s", name)
                    .isEqualTo(new TreeSet<>(contract.required("responses").propertyNames()));
            same(name + " request", Contract.publicApi(), contract.at("/requestBody/content/application~1json/schema"),
                    docs, ours.at("/requestBody/content/application~1json/schema"));
            contract.required("responses").properties().forEach(answer -> {
                if (answer.getKey().startsWith("2")) {
                    same(name + " " + answer.getKey(), Contract.publicApi(),
                            Contract.resolve(answer.getValue()).at("/content/application~1json/schema"), docs,
                            anyContent(ours.required("responses").required(answer.getKey())));
                }
            });
        })).toList();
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
        return schema.has("allOf") ? Contract.merged(schema) : schema;
    }

    private static TreeSet<String> names(JsonNode list) {
        var names = new TreeSet<String>();
        list.forEach(name -> {
            if (!name.isNull()) {                                          // an enum that may be null says so twice
                names.add(name.asString());
            }
        });
        return names;
    }

    private static JsonNode anyContent(JsonNode response) {
        var content = response.path("content");
        return content.isEmpty() ? content : content.iterator().next().path("schema");
    }

    private static TreeSet<String> parameters(JsonNode docs, JsonNode operation) {
        var names = new TreeSet<String>();
        var all = new ArrayList<JsonNode>();
        operation.path("parameters").forEach(all::add);
        operation.path("ofThePath").forEach(all::add);
        all.forEach(parameter -> {
            var resolved = resolve(docs, parameter);
            names.add(resolved.required("in").asString() + " " + resolved.required("name").asString());
        });
        return names;
    }

    private static TreeMap<String, JsonNode> operations(JsonNode docs, boolean oursOnly) {
        var operations = new TreeMap<String, JsonNode>();
        docs.required("paths").properties().forEach(path -> path.getValue().properties().forEach(operation -> {
            if (!oursOnly || operation.getValue().path("x-service").asString("").equals("ride-service")) {
                if (operation.getValue() instanceof ObjectNode one) {                   // not the parameters of the whole path
                    operations.put(operation.getKey() + " " + path.getKey(),
                            one.deepCopy().set("ofThePath", path.getValue().path("parameters")));
                }
            }
        }));
        return operations;
    }
}
