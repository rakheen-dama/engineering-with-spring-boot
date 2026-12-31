package com.engineeringwithspringboot.showcase.topk.loaningest.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.loaningest.support.App;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Contract;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The docs this service gives out say what contracts/openapi/handing-in.yaml says: no more, no less. */
class ApiDocsTest {

    private static final String HAND_IN = "/paths/~1v1~1loans/post";

    private final JsonNode contract = Contract.handingIn();
    private final JsonNode docs = App.shared().send(App.shared().request("/v3/api-docs")).body();

    @Test
    void theOperation() {
        assertThat(docs.required("paths").propertyNames()).containsExactly("/v1/loans");
        assertThat(docs.at("/paths/~1v1~1loans").propertyNames()).containsExactly("post");
        var promised = contract.at(HAND_IN);
        var given = docs.at(HAND_IN);
        assertThat(given.required("operationId")).isEqualTo(promised.required("operationId"));
        assertThat(new TreeSet<>(given.required("responses").propertyNames())).isEqualTo(new TreeSet<>(promised.required("responses").propertyNames()));
        assertThat(given.required("parameters")).hasSize(1);
        var key = given.required("parameters").get(0);
        assertThat(key.required("name").asString()).isEqualTo("Idempotency-Key");
        assertThat(key.required("required").asBoolean()).isTrue();
        assertThat(key.at("/schema/pattern")).isEqualTo(promised.at("/parameters/0/schema/pattern"));
        assertThat(docs.at("/components/securitySchemes/deskPass/scheme").asString()).isEqualTo("bearer");
        assertThat(docs.required("security").get(0).has("deskPass")).isTrue();
        assertThat(docs.toString()).doesNotContain("X-Caller-Token", "/actuator", "desk-id", "deskId");
    }

    @Test
    void theBodies() {
        same("request", contract.at(HAND_IN + "/requestBody/content/application~1json/schema"), docs.at(HAND_IN + "/requestBody/content/application~1json/schema"));
        same("202", contract.at(HAND_IN + "/responses/202/content/application~1json/schema"), docs.at(HAND_IN + "/responses/202/content/application~1json/schema"));
        same("422", contract.at("/components/schemas/Problem"), docs.at(HAND_IN + "/responses/422/content/application~1problem+json/schema"));
    }

    private void same(String where, JsonNode promised, JsonNode given) {
        promised = resolve(contract, promised);
        given = resolve(docs, given);
        for (var says : new String[] {"pattern", "minItems", "maxItems"}) {
            if (!where.startsWith("422")) {
                assertThat(given.path(says)).as("%s of %s", says, where).isEqualTo(promised.path(says));
            }
        }
        if (promised.has("properties")) {
            assertThat(new TreeSet<>(given.path("properties").propertyNames())).as(where).isEqualTo(new TreeSet<>(promised.required("properties").propertyNames()));
            assertThat(texts(given.path("required"))).as("required in %s", where).isEqualTo(texts(promised.path("required")));
            for (var field : promised.required("properties").propertyNames()) {
                same(where + "." + field, promised.required("properties").required(field), given.required("properties").required(field));
            }
        } else if (promised.has("items")) {
            same(where + "[]", promised.required("items"), given.required("items"));
        }
    }

    private static TreeSet<String> texts(JsonNode list) {
        var texts = new TreeSet<String>();
        list.forEach(text -> texts.add(text.asString()));
        return texts;
    }

    private static JsonNode resolve(JsonNode all, JsonNode schema) {
        return schema.has("$ref") ? all.at(schema.required("$ref").asString().substring(1)) : schema;
    }
}
