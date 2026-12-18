package com.engineeringwithspringboot.showcase.digitalwallet.notification.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.tracing.Tracer;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** An error names the field and what was expected, and never repeats what was sent. */
class ApiErrorsTest {

    record Order(long amount) {
    }

    @RestController
    static class Orders {

        @PostMapping("/orders")
        void order(@RequestHeader("Order-Key") String key, @RequestBody Order order) {
        }
    }

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new Orders())
            .setControllerAdvice(new ApiErrors(Tracer.NOOP, null)).build();

    @Test
    void anAddressWithNothingThere() throws Exception {
        var problem = refused(MockMvcRequestBuilders.get("/what-was-typed"), 404, "not-found");
        assertThat(problem.required("detail").asString()).doesNotContain("what-was-typed", "GET");
    }

    @Test
    void aMethodTheAddressDoesNotTake() throws Exception {
        var problem = refused(MockMvcRequestBuilders.patch("/orders"), 405, "method-not-allowed");
        assertThat(problem.required("detail").asString()).doesNotContain("PATCH");
    }

    @Test
    void aBodyOfAnotherType() throws Exception {
        var problem = refused(MockMvcRequestBuilders.post("/orders").header("Order-Key", "k")
                .contentType("text/what-was-typed").content("x"), 415, "unsupported-media-type");
        assertThat(problem.required("detail").asString()).doesNotContain("what-was-typed");
    }

    @Test
    void aHeaderThatIsMissingIsNamed() throws Exception {
        var problem = refused(order("{\"amount\":1}"), 400, "invalid-request");
        assertThat(problem.required("detail").asString()).isEqualTo("Order-Key: is required");
    }

    @Test
    void aNumberTooLargeToBeOneIsNamed() throws Exception {
        var problem = refused(order("{\"amount\":99999999999999999999}").header("Order-Key", "k"), 400, "invalid-request");
        assertThat(problem.required("detail").asString()).isEqualTo("amount: is out of range");
    }

    private static MockHttpServletRequestBuilder order(String body) {
        return MockMvcRequestBuilders.post("/orders").contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private JsonNode refused(AbstractMockHttpServletRequestBuilder<?> request, int status, String code) throws Exception {
        var response = mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(status);
        var problem = JsonMapper.shared().readTree(response.getContentAsString());
        assertThat(problem.required("code").asString()).isEqualTo(code);
        return problem;
    }
}
