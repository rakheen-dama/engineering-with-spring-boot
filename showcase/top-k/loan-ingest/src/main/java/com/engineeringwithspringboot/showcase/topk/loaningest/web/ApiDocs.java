package com.engineeringwithspringboot.showcase.topk.loaningest.web;

import com.engineeringwithspringboot.showcase.topk.loaningest.support.Refused.Code;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.util.List;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The API docs say what contracts/openapi/handing-in.yaml says, which is what desks see at the gateway. */
@Configuration(proxyBeanMethods = false)
class ApiDocs {

    private static final String PROBLEM = "Problem";

    @Bean
    OpenAPI about() {
        return new OpenAPI().info(new Info().title("Dueslip, handing in loans").version("1"))
                .components(new Components().addSecuritySchemes("deskPass",
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").description("a desk's pass")))
                .addSecurityItem(new SecurityRequirement().addList("deskPass"));
    }

    /** Added late: springdoc drops schemas that no controller mentions. */
    @Bean
    OpenApiCustomizer problem() {
        return docs -> {
            var field = "FieldProblem";
            Schema<?> wrong = new ObjectSchema().addProperty("field", new StringSchema()).addProperty("message", new StringSchema());
            wrong.setRequired(List.of("field", "message"));
            docs.getComponents().addSchemas(field, wrong);
            Schema<?> problem = new ObjectSchema()
                    .addProperty("type", new StringSchema()).addProperty("title", new StringSchema())
                    .addProperty("status", new IntegerSchema()).addProperty("detail", new StringSchema())
                    .addProperty("code", new StringSchema())
                    .addProperty("refused", new ArraySchema().items(new IntegerSchema())
                            .description("422: the places in the list, from 0, of every loan that is too old or ahead"))
                    .addProperty("errors", new ArraySchema().items(new Schema<>().$ref(field)).description("400: what is wrong with which field"))
                    .addProperty("service", new StringSchema().description("502, 504 and the gateway's busy"))
                    .description("An error (RFC 9457). Programs read the code, people the detail");
            problem.setRequired(List.of("status", "detail", "code"));
            docs.getComponents().addSchemas(PROBLEM, problem);
        };
    }

    @Bean
    OperationCustomizer problems() {
        return (operation, method) -> {
            var may = method.getMethodAnnotation(MayAnswer.class);
            if (may != null) {
                Stream.of(may.value()).collect(Collectors.groupingBy(code -> code.status().value(), TreeMap::new,
                        Collectors.mapping(Code::key, Collectors.joining(", ")))).forEach((status, codes) ->
                        operation.getResponses().addApiResponse(status.toString(), problem(codes)));
                operation.getResponses().addApiResponse("502", problem("upstream-unavailable, from the gateway"));
                operation.getResponses().addApiResponse("504", problem("upstream-timeout, from the gateway"));
            }
            return operation;
        };
    }

    private static ApiResponse problem(String codes) {
        return new ApiResponse().description(codes).content(new Content().addMediaType("application/problem+json",
                new MediaType().schema(new Schema<>().$ref(PROBLEM))));
    }
}
